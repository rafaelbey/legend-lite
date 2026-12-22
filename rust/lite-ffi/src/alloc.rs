// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! The library's allocator (stage G5, the parser gate's item 7; docs/rust-port/PARSER_BENCH.md, "The allocator"): small
//! blocks from per-thread free lists, everything else from the system's allocator.
//!
//! Why: a parse is small allocations -- a node, a name's units, a list -- about 75 of them for a 100-byte expression,
//! 1,500 for a 4 KB model text, and the platform's allocator was over half of a parse's time (macOS: `sample` of the
//! parser benchmark, 58% of the on-CPU samples of the small set's expressions in `libsystem_malloc` and the clock it
//! reads), and it did not scale across threads. A JVM allocates by moving a pointer in a thread's own buffer; this is
//! the nearest thing with a `free`: a block of at most [`MAX_SMALL`] bytes comes off the calling thread's list of its
//! size class and goes back onto the freeing thread's -- a few instructions, no lock.
//!
//! How:
//! - [`CLASSES`] size classes: every 16 bytes to 128, then four a doubling to [`MAX_SMALL`]. A block is 16-aligned.
//!   A request larger than that, or aligned past 16, is the system allocator's, untouched.
//! - A thread's cache holds a free list per class and a chunk it carves new blocks from ([`CHUNK`] bytes of the system
//!   allocator's, never given back). A list that reaches a batch is set aside whole and the one set aside before it
//!   goes to the process's pool (a worker frees what another thread allocated: `lite_free` runs on the caller's
//!   thread, the parse on its worker); an empty list takes the one set aside, then a batch of the pool's, before it
//!   carves. The pool is a list of batches per class behind a spin lock held for a pointer swap.
//! - A thread that ends hands everything it holds to the pool. An allocation on a thread whose cache is already gone
//!   (a destructor that runs after it) goes to the system allocator at the class's size, a free to the pool.
//! - Small blocks are never returned to the system: the process keeps the most small-block memory it ever held at
//!   once, ready for the next call. (Measured: the parser benchmark's peak RSS rows.)
//!
//! Nothing here allocates through the global allocator, takes a std lock, or panics.

use std::alloc::{GlobalAlloc, Layout, System};
use std::cell::UnsafeCell;
use std::ptr;
use std::sync::atomic::{AtomicBool, Ordering};

/// The largest block the lists hold.
pub const MAX_SMALL: usize = 1024;

/// The size classes: 16, 32 .. 128 (8), then 160, 192, 224, 256, 320 .. 1024 (12).
pub const CLASSES: usize = 20;

/// The bytes a thread takes from the system allocator at a time to carve blocks from.
pub const CHUNK: usize = 64 << 10;

/// Every block's alignment.
const ALIGN: usize = 16;

/// The class of a size in `1..=MAX_SMALL` (0 is asked as 1).
// (the spelling the allocator was measured with; `div_ceil` is the same value)
#[allow(clippy::manual_div_ceil)]
#[inline(always)]
fn class_of(size: usize) -> usize {
    if size <= 128 {
        (size.max(1) + 15) / 16 - 1
    } else {
        let s = size - 1;
        let lg = (usize::BITS - 1 - s.leading_zeros()) as usize;
        8 + (lg - 7) * 4 + ((s >> (lg - 2)) & 3)
    }
}

/// A class's block size.
#[inline(always)]
fn size_of_class(class: usize) -> usize {
    if class < 8 {
        (class + 1) * 16
    } else {
        let (octave, step) = ((class - 8) / 4, (class - 8) % 4);
        (5 + step) << (octave + 5)
    }
}

/// The blocks a thread hands to the pool, or takes from it, at once: about 16 KiB of a class, at least 8 blocks.
#[inline(always)]
fn batch_of(class: usize) -> u32 {
    let n = (16 << 10) / size_of_class(class);
    if n < 8 { 8 } else { n as u32 }
}

/// Whether a layout is the lists' (else the system allocator's).
#[inline(always)]
fn small(layout: &Layout) -> bool {
    layout.size() <= MAX_SMALL && layout.align() <= ALIGN
}

/// A free block's first word: the next block of its list. Its second word, on the first block of a batch in the pool:
/// the next batch.
#[inline(always)]
unsafe fn next(block: *mut u8) -> *mut u8 {
    // SAFETY: a free block is at least 16 bytes, 16-aligned, and owned by the list that holds it
    unsafe { block.cast::<*mut u8>().read() }
}

#[inline(always)]
unsafe fn set_next(block: *mut u8, to: *mut u8) {
    // SAFETY: as `next`
    unsafe { block.cast::<*mut u8>().write(to) }
}

#[inline(always)]
unsafe fn next_batch(block: *mut u8) -> *mut u8 {
    // SAFETY: as `next`; the second word is within the block's 16 bytes
    unsafe { block.cast::<*mut u8>().add(1).read() }
}

#[inline(always)]
unsafe fn set_next_batch(block: *mut u8, to: *mut u8) {
    // SAFETY: as `next_batch`
    unsafe { block.cast::<*mut u8>().add(1).write(to) }
}

/// A thread's free lists and the chunk it carves from.
///
/// A class has the list in use and at most one spare, a whole batch: a list that reaches a batch becomes the spare
/// (the spare before it goes to the pool), an empty one takes the spare before it asks the pool -- a pointer each
/// way, no list is ever walked.
struct Cache {
    /// The list in use: its first block.
    heads: [*mut u8; CLASSES],
    /// The block after a list's first, read when the first became the first -- one allocation early. A list is a
    /// chain through its blocks, and after a large tree is freed the chain runs through memory no cache holds: read
    /// when needed, every allocation waits a memory access for the one before it (measured: the 40 largest model
    /// texts parsed 30% slower than under the system allocator); read a block early, the access overlaps the
    /// caller's work on the block before.
    aheads: [*mut u8; CLASSES],
    /// How many blocks a list in use holds, at most: what decides it is a batch, never what its end is (a batch a
    /// thread left at its end may be short).
    counts: [u32; CLASSES],
    spares: [*mut u8; CLASSES],
    bump: *mut u8,
    left: usize,
}

impl Cache {
    const EMPTY: Cache = Cache {
        heads: [ptr::null_mut(); CLASSES],
        aheads: [ptr::null_mut(); CLASSES],
        counts: [0; CLASSES],
        spares: [ptr::null_mut(); CLASSES],
        bump: ptr::null_mut(),
        left: 0,
    };

    /// `list` (null-ended, at most `count` blocks) is the class's list in use.
    #[inline(always)]
    unsafe fn use_list(&mut self, class: usize, list: *mut u8, count: u32) {
        self.heads[class] = list;
        // SAFETY: a non-null `list` is a free block of this thread's
        self.aheads[class] = if list.is_null() { list } else { unsafe { next(list) } };
        self.counts[class] = if list.is_null() { 0 } else { count };
    }

    #[inline(always)]
    unsafe fn take(&mut self, class: usize) -> *mut u8 {
        let head = self.heads[class];
        if !head.is_null() {
            let ahead = self.aheads[class];
            self.heads[class] = ahead;
            if ahead.is_null() {
                self.counts[class] = 0;
            } else {
                // SAFETY: `ahead` is a free block of this thread's list
                self.aheads[class] = unsafe { next(ahead) };
                self.counts[class] = self.counts[class].saturating_sub(1);
            }
            return head;
        }
        // SAFETY: the list is empty
        unsafe { self.refill(class) }
    }

    /// A block for an empty list: the spare's, else a batch of the pool's, else a batch carved off the chunk (a new
    /// chunk when it is spent).
    #[cold]
    #[inline(never)]
    unsafe fn refill(&mut self, class: usize) -> *mut u8 {
        let mut batch = self.spares[class];
        if batch.is_null() {
            // SAFETY: the pool's batches are lists of free blocks of this class
            batch = unsafe { POOL.pop(class) };
        } else {
            self.spares[class] = ptr::null_mut();
        }
        if !batch.is_null() {
            // SAFETY: `batch` is the first block of a list this thread now owns
            unsafe { self.use_list(class, next(batch), batch_of(class) - 1) };
            return batch;
        }
        let size = size_of_class(class);
        if self.left < size {
            // SAFETY: the chunk's rest is this thread's
            unsafe { self.chunk_rest() };
            // SAFETY: a non-zero size, a power-of-two alignment
            let chunk = unsafe { System.alloc(Layout::from_size_align_unchecked(CHUNK, ALIGN)) };
            if chunk.is_null() {
                return chunk;
            }
            self.bump = chunk;
            self.left = CHUNK;
        }
        // a batch at once (as much of one as the chunk still holds), so the pool is asked once a batch, not once
        // a block: the first block is the answer, the rest are the list, in the chunk's order
        let blocks = (self.left / size).min(batch_of(class) as usize);
        let first = self.bump;
        // SAFETY: `blocks * size <= left` bytes remain of the chunk at `bump`, 16-aligned, this thread's
        unsafe {
            let mut list = ptr::null_mut();
            let mut block = first.add(blocks * size);
            for _ in 1..blocks {
                block = block.sub(size);
                set_next(block, list);
                list = block;
            }
            self.bump = first.add(blocks * size);
            self.use_list(class, list, blocks as u32 - 1);
        }
        self.left -= blocks * size;
        first
    }

    /// What is left of the chunk, onto the lists it still makes blocks for, largest first.
    unsafe fn chunk_rest(&mut self) {
        while self.left >= ALIGN {
            let fits = class_of_at_most(self.left);
            let block = self.bump;
            // SAFETY: `block` is `left` bytes of this thread's chunk, 16-aligned, at least the class's size
            unsafe {
                self.bump = self.bump.add(size_of_class(fits));
                self.left -= size_of_class(fits);
                self.give(block, fits);
            }
        }
        self.left = 0;
    }

    #[inline(always)]
    unsafe fn give(&mut self, block: *mut u8, class: usize) {
        let head = self.heads[class];
        if self.counts[class] >= batch_of(class) {
            // SAFETY: the list in use is a batch
            return unsafe { self.give_full(block, class) };
        }
        // SAFETY: `block` is a block of this class the caller frees: at least 16 bytes, 16-aligned, now this list's
        unsafe { set_next(block, head) };
        self.heads[class] = block;
        self.aheads[class] = head;
        self.counts[class] += 1;
    }

    /// The list in use is a batch: it becomes the spare (the spare before it the pool's), and `block` a list.
    #[cold]
    #[inline(never)]
    unsafe fn give_full(&mut self, block: *mut u8, class: usize) {
        let spare = self.spares[class];
        if !spare.is_null() {
            // SAFETY: the spare is a null-ended list of free blocks of this class
            unsafe { POOL.push(class, spare) };
        }
        self.spares[class] = self.heads[class];
        // SAFETY: as in `give`
        unsafe { set_next(block, ptr::null_mut()) };
        self.heads[class] = block;
        self.aheads[class] = ptr::null_mut();
        self.counts[class] = 1;
    }

    /// Everything to the pool: a thread's end.
    unsafe fn hand_all(&mut self) {
        // SAFETY: the thread's own chunk and lists, each a null-ended list of free blocks of its class
        unsafe {
            self.chunk_rest();
            for class in 0..CLASSES {
                for list in [self.spares[class], self.heads[class]] {
                    if !list.is_null() {
                        POOL.push(class, list);
                    }
                }
                self.spares[class] = ptr::null_mut();
                self.use_list(class, ptr::null_mut(), 0);
            }
        }
    }
}

/// The largest class whose block is at most `bytes` (`bytes >= 16`).
fn class_of_at_most(bytes: usize) -> usize {
    let bytes = bytes.min(MAX_SMALL);
    let class = class_of(bytes);
    if size_of_class(class) <= bytes {
        class
    } else {
        class - 1
    }
}

/// The process's pool: per class, a list of batches (each a list of free blocks, linked through the first block's
/// second word), behind a spin lock of its own.
struct Pool {
    locks: [AtomicBool; CLASSES],
    heads: UnsafeCell<[*mut u8; CLASSES]>,
}

// SAFETY: a class's head is read and written under that class's lock alone
unsafe impl Sync for Pool {}

static POOL: Pool = Pool {
    locks: [const { AtomicBool::new(false) }; CLASSES],
    heads: UnsafeCell::new([ptr::null_mut(); CLASSES]),
};

impl Pool {
    #[inline]
    fn lock(&self, class: usize) {
        while self.locks[class]
            .compare_exchange_weak(false, true, Ordering::Acquire, Ordering::Relaxed)
            .is_err()
        {
            std::hint::spin_loop();
        }
    }

    #[inline]
    fn unlock(&self, class: usize) {
        self.locks[class].store(false, Ordering::Release);
    }

    /// A batch of the class's, or null.
    unsafe fn pop(&self, class: usize) -> *mut u8 {
        self.lock(class);
        // SAFETY: under the class's lock; a head is the first block of a batch
        let batch = unsafe {
            let heads = self.heads.get();
            let batch = (*heads)[class];
            if !batch.is_null() {
                (*heads)[class] = next_batch(batch);
            }
            batch
        };
        self.unlock(class);
        batch
    }

    /// A batch (a null-ended list of free blocks of the class) to the pool.
    unsafe fn push(&self, class: usize, batch: *mut u8) {
        self.lock(class);
        // SAFETY: under the class's lock; `batch` is a free block, the caller's until now
        unsafe {
            let heads = self.heads.get();
            set_next_batch(batch, (*heads)[class]);
            (*heads)[class] = batch;
        }
        self.unlock(class);
    }
}

/// A thread's cache, handed to the pool when the thread ends.
struct Local(UnsafeCell<Cache>);

impl Drop for Local {
    fn drop(&mut self) {
        // SAFETY: the thread's own cache, at its end; nothing else holds it
        unsafe { (*self.0.get()).hand_all() }
    }
}

thread_local! {
    static CACHE: Local = const { Local(UnsafeCell::new(Cache::EMPTY)) };
}

/// The library's allocator: see the module.
pub struct LiteAlloc;

// SAFETY: a small block is `size_of_class(class_of(size)) >= size` bytes, 16-aligned, owned by exactly one of: its
// user, a thread's list, the pool; `dealloc` and `realloc` decide small or not from the layout `alloc` was given, as
// `GlobalAlloc` promises it is; everything else is the system allocator's own contract.
unsafe impl GlobalAlloc for LiteAlloc {
    #[inline]
    unsafe fn alloc(&self, layout: Layout) -> *mut u8 {
        if !small(&layout) {
            // SAFETY: the caller's layout
            return unsafe { System.alloc(layout) };
        }
        let class = class_of(layout.size());
        // SAFETY: the cache is this thread's alone, and nothing in `take` re-enters the allocator
        match CACHE.try_with(|c| unsafe { (*c.0.get()).take(class) }) {
            Ok(block) => block,
            // the thread's cache is gone (a destructor running after it): the system's, at the class's size, so the
            // block can go onto a list when it is freed
            // SAFETY: a non-zero size, a power-of-two alignment
            Err(_) => unsafe { System.alloc(Layout::from_size_align_unchecked(size_of_class(class), ALIGN)) },
        }
    }

    #[inline]
    unsafe fn dealloc(&self, block: *mut u8, layout: Layout) {
        if !small(&layout) {
            // SAFETY: the caller's block and layout
            return unsafe { System.dealloc(block, layout) };
        }
        let class = class_of(layout.size());
        // SAFETY: as in `alloc`; the block is the caller's to free
        if CACHE.try_with(|c| unsafe { (*c.0.get()).give(block, class) }).is_err() {
            // SAFETY: a batch of one
            unsafe {
                set_next(block, ptr::null_mut());
                POOL.push(class, block);
            }
        }
    }

    #[inline]
    unsafe fn alloc_zeroed(&self, layout: Layout) -> *mut u8 {
        if !small(&layout) {
            // SAFETY: the caller's layout
            return unsafe { System.alloc_zeroed(layout) };
        }
        // SAFETY: the caller's layout; a block of at least `size` bytes
        unsafe {
            let block = self.alloc(layout);
            if !block.is_null() {
                ptr::write_bytes(block, 0, layout.size());
            }
            block
        }
    }

    #[inline]
    unsafe fn realloc(&self, block: *mut u8, layout: Layout, new_size: usize) -> *mut u8 {
        // SAFETY: `new_size` with the old alignment is a valid layout, as `GlobalAlloc::realloc` promises
        let new_layout = unsafe { Layout::from_size_align_unchecked(new_size, layout.align()) };
        match (small(&layout), small(&new_layout)) {
            // the system's own, both ways
            // SAFETY: the caller's block, layout and size
            (false, false) => unsafe { System.realloc(block, layout, new_size) },
            // the block's class holds the new size already
            (true, true) if class_of(layout.size()) == class_of(new_size) => block,
            _ => {
                // SAFETY: a new block of the new layout, the smaller of the two sizes copied, the old one freed
                unsafe {
                    let to = self.alloc(new_layout);
                    if !to.is_null() {
                        ptr::copy_nonoverlapping(block, to, layout.size().min(new_size));
                        self.dealloc(block, layout);
                    }
                    to
                }
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_class_holds_its_sizes_and_no_smaller_class_does() {
        let mut classes = Vec::new();
        for size in 1..=MAX_SMALL {
            let class = class_of(size);
            assert!(class < CLASSES);
            assert!(size_of_class(class) >= size, "{size} in class {class}");
            assert!(
                class == 0 || size_of_class(class - 1) < size,
                "{size} fits class {}",
                class - 1
            );
            assert_eq!(size_of_class(class) % ALIGN, 0);
            if classes.last() != Some(&class) {
                classes.push(class);
            }
        }
        assert_eq!(classes, (0..CLASSES).collect::<Vec<_>>());
        assert_eq!(size_of_class(CLASSES - 1), MAX_SMALL);
        assert_eq!(class_of(0), 0);
        for bytes in (ALIGN..=2 * MAX_SMALL).step_by(ALIGN) {
            let class = class_of_at_most(bytes);
            assert!(size_of_class(class) <= bytes);
            assert!(class + 1 == CLASSES || size_of_class(class + 1) > bytes);
        }
    }

    /// A xorshift: the tests' sizes and choices, the same on every run.
    struct Rng(u64);

    impl Rng {
        fn next(&mut self) -> usize {
            self.0 ^= self.0 << 13;
            self.0 ^= self.0 >> 7;
            self.0 ^= self.0 << 17;
            self.0 as usize
        }
    }

    /// A live block: where, its layout, and the byte every one of its bytes holds.
    struct Held {
        at: usize,
        layout: Layout,
        fill: u8,
    }

    impl Held {
        fn new(layout: Layout, fill: u8, zeroed: bool) -> Held {
            // SAFETY: a non-zero size
            let at = unsafe {
                if zeroed {
                    let block = LiteAlloc.alloc_zeroed(layout);
                    assert!(
                        std::slice::from_raw_parts(block, layout.size()).iter().all(|&b| b == 0),
                        "not zeroed"
                    );
                    block
                } else {
                    LiteAlloc.alloc(layout)
                }
            };
            assert!(!at.is_null());
            assert_eq!(at as usize % layout.align(), 0, "a block of {layout:?} is misaligned");
            // SAFETY: the block is `size` bytes, this test's
            unsafe { ptr::write_bytes(at, fill, layout.size()) };
            Held {
                at: at as usize,
                layout,
                fill,
            }
        }

        /// Every byte is still the block's own: nothing else was handed the same memory.
        fn check(&self) {
            // SAFETY: the block is live and `size` bytes
            let bytes = unsafe { std::slice::from_raw_parts(self.at as *const u8, self.layout.size()) };
            assert!(
                bytes.iter().all(|&b| b == self.fill),
                "a block of {:?} was written over",
                self.layout
            );
        }

        fn resize(&mut self, new_size: usize) {
            self.check();
            // SAFETY: the block is live, of this layout; the new size is non-zero
            let to = unsafe { LiteAlloc.realloc(self.at as *mut u8, self.layout, new_size) };
            assert!(!to.is_null());
            assert_eq!(to as usize % self.layout.align(), 0);
            let kept = self.layout.size().min(new_size);
            // SAFETY: the new block is `new_size` bytes
            unsafe {
                assert!(
                    std::slice::from_raw_parts(to, kept).iter().all(|&b| b == self.fill),
                    "realloc lost bytes"
                );
                ptr::write_bytes(to, self.fill, new_size);
            }
            self.at = to as usize;
            self.layout = Layout::from_size_align(new_size, self.layout.align()).unwrap();
        }

        fn free(self) {
            self.check();
            // SAFETY: the block is live, of this layout, freed once
            unsafe { LiteAlloc.dealloc(self.at as *mut u8, self.layout) };
        }
    }

    fn some_layout(rng: &mut Rng) -> Layout {
        // sizes around every class's edge and past the lists', every alignment a Rust type has and two past 16
        let size = match rng.next() % 4 {
            0 => 1 + rng.next() % 64,
            1 => 1 + rng.next() % (MAX_SMALL + 64),
            2 => size_of_class(rng.next() % CLASSES) + rng.next() % 3 - 1,
            _ => MAX_SMALL + rng.next() % (3 * CHUNK),
        };
        let align = [1, 2, 4, 8, 16, 16, 8, 32, 64][rng.next() % 9];
        Layout::from_size_align(size.max(1), align).unwrap()
    }

    fn churn(seed: u64, rounds: usize, keep: usize) -> Vec<Held> {
        let mut rng = Rng(seed);
        let mut held: Vec<Held> = Vec::new();
        for round in 0..rounds {
            match rng.next() % 8 {
                0..=3 => held.push(Held::new(
                    some_layout(&mut rng),
                    (round % 251) as u8 + 1,
                    rng.next().is_multiple_of(5),
                )),
                4 | 5 if !held.is_empty() => {
                    let i = rng.next() % held.len();
                    held.swap_remove(i).free();
                }
                6 if !held.is_empty() => {
                    let i = rng.next() % held.len();
                    let to = some_layout(&mut rng).size();
                    held[i].resize(to);
                }
                _ => {}
            }
            if held.len() > keep {
                let i = rng.next() % held.len();
                held.swap_remove(i).free();
            }
        }
        for h in &held {
            h.check();
        }
        held
    }

    #[test]
    fn blocks_never_overlap_and_a_realloc_keeps_its_bytes() {
        for h in churn(0x4c49_5445_4735_0007, 200_000, 2_000) {
            h.free();
        }
    }

    #[test]
    fn a_block_freed_on_another_thread_and_a_thread_s_end_lose_nothing() {
        // four threads allocate and hand what they hold to the next one, which checks and frees it and ends;
        // the last hands its own to this thread: every list crosses a thread, and every cache goes to the pool
        let mut handed: Vec<Held> = Vec::new();
        for t in 0..4u64 {
            let before = std::mem::take(&mut handed);
            handed = std::thread::spawn(move || {
                for h in before {
                    h.free();
                }
                churn(0x9E37_79B9_7F4A_7C15 ^ t, 60_000, 3_000)
            })
            .join()
            .expect("a churning thread");
        }
        // at once, on eight threads: the pool's locks
        let all: Vec<_> = (0..8u64)
            .map(|t| std::thread::spawn(move || churn(0xD1B5_4A32_D192_ED03 ^ t, 60_000, 1_000)))
            .collect();
        for (i, thread) in all.into_iter().enumerate() {
            let theirs = thread.join().expect("a churning thread");
            if i % 2 == 0 {
                handed.extend(theirs);
            } else {
                std::thread::spawn(move || theirs.into_iter().for_each(Held::free))
                    .join()
                    .expect("a freeing thread");
            }
        }
        for h in handed {
            h.free();
        }
        // what the ended threads held is the pool's: the same sizes again are answered and whole
        for h in churn(0x4c49_5445_4735_0008, 50_000, 2_000) {
            h.free();
        }
    }
}
