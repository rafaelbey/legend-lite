// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! The Rust dialects held to Java's own answers: every statement the golden oracles hold for a dialect (`LITE_ORACLES`,
//! the oracle files separated by whitespace, as Bazel's `$(rootpaths)` writes them: JSON lines of `{dialect, config?,
//! fresh, op, kind, mir, answer}`), answered by a fresh Rust dialect of that name and compared with what the JVM's
//! fresh dialect answered -- the SQL text exactly, a statement's binds, regions and raise sites as Java's record text
//! (its `sites`, main's raise sites at `8d6bc27c5`: an answer frozen before main's statements carried sites holds
//! none, and is read as a statement of no site), a refusal by its class and message. An input both oracles hold (the
//! same op, configuration and MirJson) is one statement, so a dialect's count is of its distinct inputs. A line's
//! configuration is the seam spec's further fields: H2's `{"settings":[[name, value], ...]}`, main's `new
//! H2(List<Setting>)` (since the merge of main at `2a35b99442`, the owner's ruling 54); null the product's. A
//! configuration the seam refuses -- a `{"style":"upstream"}` or `{"style":"harness"}` line (the styles went 2026-12-08
//! with main's, ruling 54; the oracles' style lines re-keyed by stage D's re-freeze the same day, so none is left) or
//! `"engineScanOrder":true` (main's B9, 2026-12-02) -- is answered by that refusal, as the JVM's shim would be. (The
//! engine-text dialects, `EngineStyleH2`, `EngineStyleDB2` and `EngineStyleComposite`, and their own ops went
//! 2026-11-30, as main's A2 deleted the Java printers.) One op the arms carry: `facts` (input `{}`, answered by the
//! text of the facts a dialect's settings may move, [`facts_text`]); a line whose op is `raw` (a raw statement's text,
//! the dialect's `raw`) is no op since 2026-12-08 (main's SqlDialect.raw went, #153 `85546560c6`; the owner's ruling
//! 54) and fails here, its lines deleted from the oracles. Two ops of the dialect itself carry inputs of their own
//! (main's at `4dfbb5b76`, the stage A arms): `deliver`,
//! its input the seam's `payload` (`{"source", "elements", "boundBefore", "runValues"}`) and its answer the delivered
//! source's compact MirJson, and `csvLoad`, its input a MIR loadCsv and its answer `CsvLoad`'s record text; one is no
//! dialect's but every dialect's (the provider asks DuckDb's), `sharedRelationsInPlace`, its input a MIR query and its
//! answer the query with each shared relation written in place, as compact MirJson (main's `SharedRelationsInPlace`,
//! which `BodyDriver.planValue` asks through the seam); one more, `passed` (main's `AnsiSqlRenderer.passed`, which the
//! cast-and-case census reads through `PassedTrees`): its input a MIR query and its answer the query after the
//! dialect's render passes, as compact MirJson.
//!
//! One test per dialect asserts THE EXACT ASSERTION (2026-12-23, the SQL generation gate's item 1; [`verdict`]): per
//! op, identical + listed = total, 0 unlisted, and -- where `LITE_DIALECT_COUNTS` names the committed counts
//! (`tests/dialect-counts.tsv`; the Bazel target, which reads every committed oracle) -- the counts and the floor
//! (`tests/<dialect>-floor.txt`, or the file of that name among `LITE_DIALECT_FLOORS`: the identical count) are the
//! committed ones exactly; a run over a part of the oracles names no counts and holds the floor as a lower bound. The
//! counts are printed in the test's log, passing or not; `LITE_DIALECT_COUNTS_OUT` names a directory to write them to.
//! What must be red is red, in three tests that need no oracle (a planted moved answer, counts that are not the
//! committed ones, a stale row of the list, Java's crashes answered otherwise than listed).
//! A statement the deliberate list names (2026-12-01, stage B's
//! B3: `LITE_DIALECT_DELIBERATE`, else `rust/oracles/mir/deliberate-differences.tsv`; [`Deliberate`]) is held to the list
//! instead -- Rust's answer the one named there, Java's frozen answer one of the two named -- and counted apart, never
//! identical: a Java answer that is implementation-defined (register S1113). With `LITE_DIALECT_JAVA_CRASHES` set the
//! oracles are Java's JDK crashes (the stage B lead's rule, 2026-11-30: `rust/oracles/mir/crashes.jsonl.zst`): no answer
//! is compared and no floor read, and each dialect must answer every statement without a panic; what Rust answers each
//! with is tallied by Java's crash class and, where `LITE_DIALECT_CRASH_CLASSES` names
//! `rust/oracles/mir/listed-differences.tsv`, held to its `error-only crash-to-error` rows exactly. Each prints the counts
//! by op and by MIR kind, the first mismatches, and each mismatch's likely cause: the pass whose signature its first
//! difference carries, else the first pass, in the order the dialect runs its passes, whose trigger the statement holds
//! (`rust/lite-dialect/PARITY.md`).
//! With `LITE_DIALECT_MISMATCHES` naming a directory, each dialect writes its every mismatch to `<dialect>.txt` there
//! (and the seam test its every difference to `seam-<dialect>.txt`, each tagged by the check it failed).
//!
//! A typing test holds the typing rules (`lite_dialect::typing`, Java's `SqlTyping`) to the facts Java stored on every
//! node of every distinct statement of the oracles. A seam test per dialect holds the seam (`lite_dialect::dispatch`,
//! `SEAM.md`) to the renderer: every op of the dialect's statements answered through it exactly as a direct call
//! answers it.

use lite_dialect::rewriter::{Rw, SqlRewriter, rewrite};
use lite_dialect::seam::{open, read_statement, sites_json, statement_json};
use lite_dialect::statement::list_text;
use lite_dialect::{DataPayload, Refusal, RenderedStatement, SqlDialect, dispatch};
use lite_json::{Node, Obj, parse_with_depth, to_compact};
use lite_sql::{
    AggFn, ColumnKind, ColumnType, JoinKind, MAX_DEPTH, Origin, Projection, Scalar, SqlDml, SqlExpr, SqlFn, SqlQuery,
    SqlSelect, SqlSource, SqlType, TypeFact, read_ddl, read_dml, read_query, read_source, write_query, write_source,
};
use std::collections::hash_map::DefaultHasher;
use std::collections::{BTreeMap, HashMap, HashSet};
use std::fmt::Write as _;
use std::hash::{Hash, Hasher};
use std::io::{BufRead, BufReader};

const SHOWN: usize = 30;

// ==================================================================
// The dialects
// ==================================================================

#[test]
#[ignore = "reads the JVM's oracles named by LITE_ORACLES"]
fn duckdb_renders_as_java_does() {
    renders_as_java_does("DuckDb");
}

#[test]
#[ignore = "reads the JVM's oracles named by LITE_ORACLES"]
fn h2_renders_as_java_does() {
    renders_as_java_does("H2");
}

#[test]
#[ignore = "reads the JVM's oracles named by LITE_ORACLES"]
fn the_seam_answers_as_duckdbs_renderer_does() {
    the_seam_answers_as_the_renderer_does("DuckDb");
}

#[test]
#[ignore = "reads the JVM's oracles named by LITE_ORACLES"]
fn the_seam_answers_as_h2s_renderer_does() {
    the_seam_answers_as_the_renderer_does("H2");
}

#[test]
#[ignore = "reads the JVM's oracles named by LITE_ORACLES"]
fn postgres_renders_as_java_does() {
    renders_as_java_does("Postgres");
}

#[test]
#[ignore = "reads the JVM's oracles named by LITE_ORACLES"]
fn the_seam_answers_as_postgress_renderer_does() {
    the_seam_answers_as_the_renderer_does("Postgres");
}

#[test]
#[ignore = "reads the JVM's oracles named by LITE_ORACLES"]
fn sqlite_renders_as_java_does() {
    renders_as_java_does("SQLite");
}

#[test]
#[ignore = "reads the JVM's oracles named by LITE_ORACLES"]
fn the_seam_answers_as_sqlites_renderer_does() {
    the_seam_answers_as_the_renderer_does("SQLite");
}

#[test]
#[ignore = "reads the JVM's oracles named by LITE_ORACLES"]
fn trino_renders_as_java_does() {
    renders_as_java_does("Trino");
}

#[test]
#[ignore = "reads the JVM's oracles named by LITE_ORACLES"]
fn the_seam_answers_as_trinos_renderer_does() {
    the_seam_answers_as_the_renderer_does("Trino");
}

#[test]
#[ignore = "reads the JVM's oracles named by LITE_ORACLES"]
fn databricks_renders_as_java_does() {
    renders_as_java_does("Databricks");
}

#[test]
#[ignore = "reads the JVM's oracles named by LITE_ORACLES"]
fn the_seam_answers_as_databrickss_renderer_does() {
    the_seam_answers_as_the_renderer_does("Databricks");
}

#[test]
#[ignore = "reads the JVM's oracles named by LITE_ORACLES"]
fn clickhouse_renders_as_java_does() {
    renders_as_java_does("ClickHouse");
}

#[test]
#[ignore = "reads the JVM's oracles named by LITE_ORACLES"]
fn the_seam_answers_as_clickhouses_renderer_does() {
    the_seam_answers_as_the_renderer_does("ClickHouse");
}

#[test]
#[ignore = "reads the JVM's oracles named by LITE_ORACLES"]
fn bigquery_renders_as_java_does() {
    renders_as_java_does("BigQuery");
}

#[test]
#[ignore = "reads the JVM's oracles named by LITE_ORACLES"]
fn the_seam_answers_as_bigquerys_renderer_does() {
    the_seam_answers_as_the_renderer_does("BigQuery");
}

#[test]
#[ignore = "reads the JVM's oracles named by LITE_ORACLES"]
fn snowflake_renders_as_java_does() {
    renders_as_java_does("Snowflake");
}

#[test]
#[ignore = "reads the JVM's oracles named by LITE_ORACLES"]
fn the_seam_answers_as_snowflakes_renderer_does() {
    the_seam_answers_as_the_renderer_does("Snowflake");
}

#[test]
#[ignore = "reads the JVM's oracles named by LITE_ORACLES"]
fn mariadb_renders_as_java_does() {
    renders_as_java_does("MariaDb");
}

#[test]
#[ignore = "reads the JVM's oracles named by LITE_ORACLES"]
fn the_seam_answers_as_mariadbs_renderer_does() {
    the_seam_answers_as_the_renderer_does("MariaDb");
}

#[test]
#[ignore = "reads the JVM's oracles named by LITE_ORACLES"]
fn mysql_renders_as_java_does() {
    renders_as_java_does("MySql");
}

#[test]
#[ignore = "reads the JVM's oracles named by LITE_ORACLES"]
fn the_seam_answers_as_mysqls_renderer_does() {
    the_seam_answers_as_the_renderer_does("MySql");
}

#[test]
#[ignore = "reads the JVM's oracles named by LITE_ORACLES"]
fn mongodb_renders_as_java_does() {
    renders_as_java_does("MongoDb");
}

#[test]
#[ignore = "reads the JVM's oracles named by LITE_ORACLES"]
fn the_seam_answers_as_mongodbs_renderer_does() {
    the_seam_answers_as_the_renderer_does("MongoDb");
}

/// The spec the JVM's shim of `dialect` sends (`SEAM.md`), with a configured dialect's configuration's fields.
fn spec(dialect: &str, config: Option<&Obj>) -> String {
    let mut spec = Obj::new();
    spec.insert("dialect", Node::Str(dialect.to_owned()));
    spec.insert("server", Node::Null);
    if let Some(config) = config {
        for (k, v) in config.iter() {
            spec.insert(k, v.clone());
        }
    }
    to_compact(&Node::Obj(spec))
}

/// A fresh dialect, made as the seam makes it, or the seam's refusal of its spec (a configuration no field of a spec
/// carries since the merge of main at `2a35b99442`: a frozen style, ruling 54).
fn fresh(dialect: &str, config: Option<&Obj>) -> Result<Box<dyn SqlDialect>, Refusal> {
    open(&spec(dialect, config))
}

// ==================================================================
// The oracles
// ==================================================================

/// The oracle files `LITE_ORACLES` names.
fn oracles() -> Vec<String> {
    let paths = std::env::var("LITE_ORACLES")
        .expect("LITE_ORACLES is unset: it names the JVM's oracle files (JSON lines), separated by whitespace");
    let paths: Vec<String> = paths.split_whitespace().map(str::to_owned).collect();
    assert!(!paths.is_empty(), "LITE_ORACLES names no file");
    paths
}

/// The test thread's stack: the renderer recurses with the tree, which nests thousands deep (`LITE_DIALECT_STACK_MB`
/// measures how deep).
fn on_a_big_stack<T: Send + 'static>(f: impl FnOnce() -> T + Send + 'static) -> T {
    let stack_mb: usize = std::env::var("LITE_DIALECT_STACK_MB")
        .ok()
        .and_then(|v| v.parse().ok())
        .unwrap_or(256);
    std::thread::Builder::new()
        .stack_size(stack_mb << 20)
        .spawn(f)
        .unwrap()
        .join()
        .unwrap()
}

/// One distinct oracle line: where it was first read, and the line.
struct Entry {
    at: String,
    line: String,
}

/// Each oracle line `keep` takes (by its text), in order: where it was read, and the line. Answers each oracle file's
/// count of lines taken.
fn each_line(keep: &dyn Fn(&str) -> bool, each: &mut dyn FnMut(String, String)) -> BTreeMap<String, usize> {
    let mut read = BTreeMap::new();
    for path in oracles() {
        let file = std::fs::File::open(&path).unwrap_or_else(|e| panic!("cannot open {path}: {e}"));
        let name = path.rsplit(['/', '\\']).next().unwrap_or(&path).to_owned();
        for (i, line) in BufReader::new(file).lines().enumerate() {
            let line = line.unwrap_or_else(|e| panic!("{path}:{}: {e}", i + 1));
            if keep(&line) {
                *read.entry(name.clone()).or_default() += 1;
                each(format!("{name}:{}", i + 1), line);
            }
        }
    }
    read
}

/// Each oracle line of `dialect`, once per distinct input (its op, its configuration and its MirJson, read from the
/// line's text); a repeated input's answer must be the first's.
fn distinct(dialect: &str) -> (Vec<Entry>, BTreeMap<String, usize>) {
    let mut seen: HashMap<u128, u128> = HashMap::new();
    let mut entries = Vec::new();
    let read = each_line(&of_dialect(dialect), &mut |at, line| {
        let k = input_key(&line);
        let answer = hash(&[raw_answer(&line)]);
        match seen.get(&k) {
            Some(first) => assert_eq!(*first, answer, "{at}: an input with two answers"),
            None => {
                seen.insert(k, answer);
                entries.push(Entry { at, line });
            }
        }
    });
    (entries, read)
}

/// The text of a line's MirJson, exactly as Java wrote it (between `"mir":` and `,"answer":`).
fn raw_mir(line: &str) -> &str {
    line.find(",\"mir\":")
        .and_then(|start| line.rfind(",\"answer\":").map(|end| &line[start + 7..end]))
        .unwrap_or_else(|| panic!("a line without a mir and an answer: {}", &line[..line.len().min(200)]))
}

fn raw_answer(line: &str) -> &str {
    &line[line.rfind(",\"answer\":").expect("a line with an answer")..]
}

/// 128 bits of the texts: two hashes, seeded apart.
fn hash(parts: &[&str]) -> u128 {
    let mut a = DefaultHasher::new();
    let mut b = DefaultHasher::new();
    0xA5u8.hash(&mut b);
    for p in parts {
        p.hash(&mut a);
        p.hash(&mut b);
    }
    (u128::from(a.finish()) << 64) | u128::from(b.finish())
}

/// A dialect's input: its op, its configuration (the first oracle's lines have none: null) and its MirJson, each the
/// text Java wrote (`{"dialect":..,"config":..,"fresh":..,"op":..,"kind":..,"mir":..,"answer":..}`).
fn input_key(line: &str) -> u128 {
    let field = |name: &str, end: &str| {
        let key = format!(",\"{name}\":");
        let start = line.find(&key)? + key.len();
        Some(&line[start..start + line[start..].find(end)?])
    };
    let op =
        field("op", ",\"kind\":").unwrap_or_else(|| panic!("a line without an op: {}", &line[..line.len().min(200)]));
    let config = field("config", ",\"fresh\":").unwrap_or("null");
    hash(&[op, config, raw_mir(line)])
}

/// The dialect's lines: the dialect is the first field.
fn of_dialect(dialect: &str) -> impl Fn(&str) -> bool {
    let prefix = format!("{{\"dialect\":\"{dialect}\",");
    move |line: &str| line.starts_with(&prefix)
}

// ==================================================================
// The deliberate differences
// ==================================================================

/// The oracles' deliberate differences (2026-12-01, the merge of main at `8d6bc27c5`, stage B's B3): the statements
/// whose Java answer is implementation-defined, each with its register row, Rust's answer and the two answers main's Java
/// gives (`rust/oracles/mir/deliberate-differences.tsv`, or the file `LITE_DIALECT_DELIBERATE` names). A listed
/// statement holds when Rust answers exactly the answer named and the frozen Java answer is one of the two named; it is
/// never counted identical, so a dialect's floor is its distinct statements less the listed ones. Register S1113: main's
/// CommonSubexpressions binds the first of two equal-size repeated nodes its IdentityHashMap iterates, which follows the
/// JVM's identity-hash stream, so main gives six SQLite statements two ways; Rust binds in a pre-order walk, one of them.
/// A statement is named by its dialect, op, configuration and MirJson text as Java wrote them, an answer by its text
/// ([`answer_text`]), each by its 64-bit FNV-1a hash ([`fnv`]).
struct Deliberate {
    listed: HashMap<(String, String, String, u64), Listed>,
}

struct Listed {
    /// the register row
    row: String,
    rust: u64,
    java: [u64; 2],
}

impl Listed {
    fn holds(&self, java: &Answer, rust: &Answer) -> bool {
        fnv(&answer_text(rust)) == self.rust && self.java.contains(&fnv(&answer_text(java)))
    }
}

impl Deliberate {
    fn load() -> Deliberate {
        // Java's crashes are compared with nothing: no list
        if std::env::var_os("LITE_DIALECT_JAVA_CRASHES").is_some() {
            return Deliberate { listed: HashMap::new() };
        }
        let path = std::env::var("LITE_DIALECT_DELIBERATE").unwrap_or_else(|_| {
            format!(
                "{}/../oracles/mir/deliberate-differences.tsv",
                option_env!("CARGO_MANIFEST_DIR").unwrap_or("rust/lite-dialect")
            )
        });
        let text =
            std::fs::read_to_string(&path).unwrap_or_else(|e| panic!("cannot read the deliberate list {path}: {e}"));
        Deliberate::parse(&path, &text).unwrap_or_else(|e| panic!("{e}"))
    }

    /// The list read from its text. A row must NAME A DIFFERENCE (2026-12-23, the SQL gate's item 1): main's two answers
    /// are two, and Rust's is one of them -- a row whose answers are one answer lists a statement that no longer
    /// differs, and is refused here (a stale row), as a malformed or a repeated one is.
    fn parse(path: &str, text: &str) -> Result<Deliberate, String> {
        let mut listed = HashMap::new();
        for l in text.lines().filter(|l| !l.is_empty() && !l.starts_with('#')) {
            let f: Vec<&str> = l.split('\t').collect();
            if f.len() != 7 {
                return Err(format!("{path}: dialect, op, config, mir, row, rust, java: {l}"));
            }
            let hex = |s: &str| u64::from_str_radix(s, 16).map_err(|e| format!("{path}: {s}: {e}"));
            let (a, b) = f[6]
                .split_once(',')
                .ok_or_else(|| format!("{path}: two Java answers: {l}"))?;
            let key = (f[0].to_owned(), f[1].to_owned(), f[2].to_owned(), hex(f[3])?);
            let row = Listed {
                row: f[4].to_owned(),
                rust: hex(f[5])?,
                java: [hex(a)?, hex(b)?],
            };
            if row.java[0] == row.java[1] || !row.java.contains(&row.rust) {
                return Err(format!(
                    "{path}: a stale row: it names no difference (main's two answers are one, or Rust's is neither): {l}"
                ));
            }
            if listed.insert(key, row).is_some() {
                return Err(format!("{path}: listed twice: {l}"));
            }
        }
        Ok(Deliberate { listed })
    }

    fn listed(&self, dialect: &str) -> usize {
        self.listed.keys().filter(|k| k.0 == dialect).count()
    }

    /// The listing of an oracle line's statement, if any (its op, configuration and MirJson read from its text).
    fn get(&self, dialect: &str, line: &str) -> Option<&Listed> {
        let field = |name: &str, end: &str| {
            let key = format!(",\"{name}\":");
            let start = line.find(&key)? + key.len();
            Some(&line[start..start + line[start..].find(end)?])
        };
        let op = field("op", ",\"kind\":")?.trim_matches('"');
        let config = field("config", ",\"fresh\":").unwrap_or("null");
        self.listed
            .get(&(dialect.to_owned(), op.to_owned(), config.to_owned(), fnv(raw_mir(line))))
    }
}

/// 64-bit FNV-1a of a text's UTF-8 bytes: a stable name for a statement or an answer in a committed list.
fn fnv(text: &str) -> u64 {
    text.bytes().fold(0xcbf2_9ce4_8422_2325, |h, b| {
        (h ^ u64::from(b)).wrapping_mul(0x0100_0000_01b3)
    })
}

/// An answer's text for the deliberate list: its kind and its fields, separated by NUL.
fn answer_text(a: &Answer) -> String {
    match a {
        Answer::Text(s) => format!("text\0{s}"),
        Answer::Null => "null".to_owned(),
        Answer::Statement {
            sql,
            binds,
            regions,
            sites,
        } => format!("statement\0{sql}\0{binds}\0{regions}\0{sites}"),
        Answer::Throws { class, message } => format!("throws\0{class}\0{message}"),
    }
}

// ==================================================================
// The differential
// ==================================================================

fn renders_as_java_does(dialect: &'static str) {
    // Java's crashes: compared with nothing, so no floor; a panic fails the test (2026-12-01)
    let crashes = std::env::var_os("LITE_DIALECT_JAVA_CRASHES").is_some();
    let floor = if crashes { 0 } else { floor(dialect) };
    let tally = on_a_big_stack(move || compare_all(dialect));
    let report = tally.report(dialect);
    eprintln!("{report}");
    // the counts, in the test's log whether or not it passes (libtest holds a passing test's `eprintln!` back; a write
    // to the process's own stderr it does not)
    log(&tally.counts_text(dialect, crashes));
    if let Ok(dir) = std::env::var("LITE_DIALECT_MISMATCHES") {
        let out = format!("{dir}/{dialect}.txt");
        std::fs::write(
            &out,
            tally
                .mismatches
                .iter()
                .map(|m| m.full.as_str())
                .collect::<Vec<_>>()
                .join("\n"),
        )
        .unwrap_or_else(|e| panic!("cannot write {out}: {e}"));
    }
    if let Ok(dir) = std::env::var("LITE_DIALECT_COUNTS_OUT") {
        let out = format!("{dir}/{dialect}.tsv");
        std::fs::write(&out, tally.counts_rows(dialect, crashes)).unwrap_or_else(|e| panic!("cannot write {out}: {e}"));
    }
    let verdict = if crashes {
        crash_verdict(dialect, &tally, pinned("LITE_DIALECT_CRASH_CLASSES").as_deref())
    } else {
        verdict(
            dialect,
            &tally,
            floor,
            // the Bazel target names the list, and reads every committed oracle: there each listed statement is met
            std::env::var_os("LITE_DIALECT_DELIBERATE").is_some(),
            pinned("LITE_DIALECT_COUNTS").as_deref(),
        )
    };
    if let Err(red) = verdict {
        panic!("{red}\n{report}");
    }
    // THE PICK'S SHARING THRESHOLD (carrier::PICK_SHARED_FROM) is above every saved and suite input: the largest
    // literal pick any statement read so far in this process asked for (the dialects' tests share the count: the last
    // line is all of them) is held at or under a tenth of it, so every one of them takes the by-value path. (Run with
    // LITE_PICK_SHARED_FROM set -- every pick on the shared path, the same answers owed -- the count is logged alone.)
    let most = lite_dialect::carrier::pick_arms_most();
    let from = lite_dialect::carrier::pick_shared_from();
    log(&format!(
        "[dialect-differential] {dialect}: the largest literal pick so far in this process: {most} WHEN arms \
         (picks share their arms past {from}; the committed threshold: {})\n",
        lite_dialect::carrier::PICK_SHARED_FROM
    ));
    if from == lite_dialect::carrier::PICK_SHARED_FROM {
        assert!(
            most <= from / 10,
            "{dialect}: a saved or suite input asks for a literal pick of {most} arms, within a tenth of the threshold"
        );
    }
    // THE CANON NEST'S SHARING THRESHOLD (texts::CANON_SHARED_FROM) is above every saved and suite input too: the
    // deepest nest of DATETIME_CANON_TEXT any statement expanded so far in this process is held under it, so every one
    // of them takes the by-value composition. (Run with LITE_CANON_SHARED_FROM=0 -- every composition shared, the
    // same answers owed -- the depth is logged alone.)
    let deepest = lite_dialect::texts::canon_nest_most();
    let from = lite_dialect::texts::canon_shared_from();
    log(&format!(
        "[dialect-differential] {dialect}: the deepest canon nest so far in this process: {deepest} levels of \
         DATETIME_CANON_TEXT (compositions are shared from {from}; the committed threshold: {})\n",
        lite_dialect::texts::CANON_SHARED_FROM
    ));
    if from == lite_dialect::texts::CANON_SHARED_FROM {
        assert!(
            deepest < from,
            "{dialect}: a saved or suite input nests DATETIME_CANON_TEXT {deepest} deep, at the sharing threshold"
        );
    }
}

/// A line of the test's log that a passing test shows too.
fn log(text: &str) {
    use std::io::Write as _;
    let mut err = std::io::stderr().lock();
    let _ = err.write_all(text.as_bytes());
    let _ = err.flush();
}

/// The text of the committed table the environment variable names (the Bazel targets name them: they read every
/// committed oracle, so the counts are held exactly; a run over a part of the oracles names none).
fn pinned(var: &str) -> Option<String> {
    let path = std::env::var(var).ok()?;
    Some(std::fs::read_to_string(&path).unwrap_or_else(|e| panic!("cannot read {var}'s {path}: {e}")))
}

/// THE EXACT ASSERTION (2026-12-23, the SQL generation gate's item 1; the owner's ruling 63): per op, every distinct
/// statement of the dialect is IDENTICAL to Java's answer (the SQL, the binds, the regions and the raise sites; a
/// refusal its class and message) or LISTED (the deliberate list's, held to the list) -- identical + listed = total, 0
/// unlisted -- and, where the committed counts are named (`counts`: tests/dialect-counts.tsv, per dialect and op the
/// total, the identical, the listed and Java's refusals among them), the counts are the committed ones, so an oracle
/// file that drops out, a statement that moves and a row that is listed without need are each red. (Until 2026-12-23
/// the test asserted `identical >= floor` alone: 0 different was read off the floor files' own statement.)
fn verdict(dialect: &str, tally: &Tally, floor: usize, every_row: bool, counts: Option<&str>) -> Result<(), String> {
    if tally.statements == 0 {
        return Err(format!("the oracles hold no {dialect} statement"));
    }
    if tally.deliberate != tally.listed_met {
        return Err(format!(
            "{dialect}: a statement the deliberate list names does not answer as it says"
        ));
    }
    if every_row && tally.listed_met != tally.listed {
        return Err(format!(
            "{dialect}: the deliberate list names statements the oracles do not hold"
        ));
    }
    let unlisted: Vec<String> = tally
        .ops
        .iter()
        .filter(|(_, c)| c.identical + c.listed != c.total)
        .map(|(op, c)| format!("{op}: {} of {}", c.total - c.identical - c.listed, c.total))
        .collect();
    if !unlisted.is_empty() || tally.identical + tally.deliberate != tally.statements {
        return Err(format!(
            "{dialect}: {} of {} statements differ from Java's and are not listed (identical {} + listed {} != total): {}",
            tally.statements - tally.identical - tally.deliberate,
            tally.statements,
            tally.identical,
            tally.deliberate,
            unlisted.join("; ")
        ));
    }
    if tally.identical < floor {
        return Err(format!(
            "{} of {} {dialect} statements render as Java's, below the floor of {floor}",
            tally.identical, tally.statements
        ));
    }
    if let Some(counts) = counts {
        if tally.identical != floor {
            return Err(format!(
                "{dialect}: {} statements are identical, and the floor says {floor}: the floor is the count",
                tally.identical
            ));
        }
        let committed = rows_of(counts, dialect);
        let measured = rows_of(&tally.counts_rows(dialect, false), dialect);
        if committed != measured {
            return Err(format!(
                "{dialect}: the counts are not the committed ones (tests/dialect-counts.tsv)\n  committed: \
                 {committed:?}\n  measured:  {measured:?}"
            ));
        }
    }
    Ok(())
}

/// Java's JDK crashes (the stage B lead's rule: compared with nothing, 0 panics): where the committed classes are named
/// (`classes`: rust/oracles/mir/listed-differences.tsv's `error-only crash-to-error` rows -- per dialect, op and Java's
/// crash class, what Rust answers and how many), the measured classes are the committed ones exactly.
fn crash_verdict(dialect: &str, tally: &Tally, classes: Option<&str>) -> Result<(), String> {
    if tally.statements == 0 {
        return Err(format!("the oracles hold no {dialect} statement"));
    }
    if let Some(classes) = classes {
        let committed = rows_of(classes, dialect);
        let measured = rows_of(&tally.counts_rows(dialect, true), dialect);
        if committed != measured {
            return Err(format!(
                "{dialect}: Java's crashes are not answered as the committed list says \
                 (rust/oracles/mir/listed-differences.tsv)\n  committed: {committed:?}\n  measured:  {measured:?}"
            ));
        }
    }
    Ok(())
}

/// A table's rows of one dialect, sorted: the lines whose first field, or whose third (the listed differences' rows:
/// class, kind, dialect, ...), is the dialect; comments and other dialects' rows left out.
fn rows_of(table: &str, dialect: &str) -> Vec<String> {
    let mut rows: Vec<String> = table
        .lines()
        .filter(|l| !l.is_empty() && !l.starts_with('#'))
        .filter(|l| {
            let f: Vec<&str> = l.split('\t').collect();
            f[0] == dialect
                || (f[0] == "error-only" && f.get(1) == Some(&"crash-to-error") && f.get(2) == Some(&dialect))
        })
        .map(str::to_owned)
        .collect();
    rows.sort();
    rows
}

/// The dialect's floor: its file among `LITE_DIALECT_FLOORS` (Bazel), else the crate's `tests/<dialect>-floor.txt`.
fn floor(dialect: &str) -> usize {
    let file = format!("{}-floor.txt", dialect.to_ascii_lowercase());
    let path = match std::env::var("LITE_DIALECT_FLOORS") {
        Ok(paths) => paths
            .split_whitespace()
            .find(|p| p.rsplit(['/', '\\']).next() == Some(file.as_str()))
            .unwrap_or_else(|| panic!("LITE_DIALECT_FLOORS names no {file}"))
            .to_owned(),
        Err(_) => format!(
            "{}/tests/{file}",
            option_env!("CARGO_MANIFEST_DIR").unwrap_or("rust/lite-dialect")
        ),
    };
    let text = std::fs::read_to_string(&path).unwrap_or_else(|e| panic!("cannot read the floor {path}: {e}"));
    text.lines()
        .map(str::trim)
        .find(|l| !l.is_empty() && !l.starts_with('#'))
        .and_then(|l| l.parse().ok())
        .unwrap_or_else(|| panic!("{path} holds no floor (a count of identical statements)"))
}

#[derive(Default)]
struct Tally {
    /// lines read, by oracle file
    read: BTreeMap<String, usize>,
    statements: usize,
    identical: usize,
    /// the identical statements that bind or have a region (their binds and regions Java's record text)
    statements_with_binds: usize,
    /// the identical statements that raise (their raise sites Java's record text)
    statements_with_sites: usize,
    /// the statements the deliberate list names that answer as it says, those met, and how many it names
    deliberate: usize,
    listed_met: usize,
    listed: usize,
    /// op -> the exact assertion's counts
    ops: BTreeMap<String, OpCount>,
    /// Java's JDK crashes (`LITE_DIALECT_JAVA_CRASHES`): (op, Java's crash class, Rust's answer) -> count
    crash_classes: BTreeMap<(String, String, String), usize>,
    /// (op or kind) -> [identical, different, refused wrongly, accepted wrongly]
    by_op: BTreeMap<String, [usize; 4]>,
    by_kind: BTreeMap<String, [usize; 4]>,
    /// Java's refusals, by class
    refusals: BTreeMap<String, usize>,
    /// cause -> count
    causes: BTreeMap<&'static str, usize>,
    /// cause -> the first examples' short diffs
    examples: BTreeMap<&'static str, Vec<String>>,
    mismatches: Vec<Mismatch>,
    /// the statements whose passes the pre-scan's audit ran ([`audit_passes`])
    audited: usize,
}

/// THE PRE-SCAN'S AUDIT of one tree (lite-dialect's `src/kinds.rs`, `ansi::passed_audited`): `q` through the dialect's
/// passes as the pipeline runs them (a pass whose scope names no kind of node the tree holds left out) and through
/// every pass (Java's pipeline), each left-out pass held to handing its tree back and refusing nothing, a plain walk
/// that says "the same tree" held to it, the scan held to hold every kind a hook is handed. The two answer the same
/// tree or the same refusal, or the test stops here.
fn audit_passes(at: &str, d: &dyn SqlDialect, q: &SqlQuery) {
    let (scanned, every) = (d.passed(q.clone()), d.passed_audited(q.clone()));
    if let Err(r) = &every
        && r.message.starts_with("PRE-SCAN AUDIT")
    {
        panic!("{at}: {}", r.message);
    }
    let same = match (&scanned, &every) {
        (Ok(a), Ok(b)) => a == b || format!("{a:?}") == format!("{b:?}"),
        (Err(a), Err(b)) => a == b,
        _ => false,
    };
    assert!(
        same,
        "{at}: the passes answer one tree with the pre-scan and another with every pass run:\n  scanned: \
         {scanned:?}\n  every: {every:?}"
    );
}

struct Mismatch {
    short: String,
    full: String,
}

/// An op's counts: its distinct statements, those identical to Java's answer, those the deliberate list holds, and
/// Java's refusals among them (compared by class and message).
#[derive(Default, Debug, PartialEq, Clone, Copy)]
struct OpCount {
    total: usize,
    identical: usize,
    listed: usize,
    refusals: usize,
}

/// Java's answer, or Rust's.
#[derive(Debug, PartialEq)]
enum Answer {
    Text(String),
    /// `{"ok": null}`: no op answers it since the engine-text dialects went (2026-11-30); read, never given
    Null,
    Statement {
        sql: String,
        binds: String,
        regions: String,
        sites: String,
    },
    Throws {
        class: String,
        message: String,
    },
}

const IDENTICAL: usize = 0;
const DIFFERENT: usize = 1;
const REFUSED_WRONGLY: usize = 2;
const ACCEPTED_WRONGLY: usize = 3;

impl Tally {
    /// The counts' rows, as the committed tables hold them: `dialect, op, total, identical, listed, refusals`
    /// (tests/dialect-counts.tsv), or over Java's crashes `error-only, crash-to-error, dialect, op, Java's class,
    /// Rust's answer's class, its message (same, less-loader-clause, differs), count`
    /// (rust/oracles/mir/listed-differences.tsv).
    fn counts_rows(&self, dialect: &str, crashes: bool) -> String {
        let mut out = String::new();
        if crashes {
            for ((op, java, rust), n) in &self.crash_classes {
                let _ = writeln!(out, "error-only\tcrash-to-error\t{dialect}\t{op}\t{java}\t{rust}\t{n}");
            }
        } else {
            for (op, c) in &self.ops {
                let _ = writeln!(
                    out,
                    "{dialect}\t{op}\t{}\t{}\t{}\t{}",
                    c.total, c.identical, c.listed, c.refusals
                );
            }
        }
        out
    }

    /// The counts for the log: each row, and the dialect's sum.
    fn counts_text(&self, dialect: &str, crashes: bool) -> String {
        let mut out = String::new();
        for row in self.counts_rows(dialect, crashes).lines() {
            let _ = writeln!(out, "[dialect-differential] {row}");
        }
        if crashes {
            let _ = writeln!(
                out,
                "[dialect-differential] {dialect}: {} of Java's JDK crashes answered, 0 panics",
                self.statements
            );
        } else {
            let _ = writeln!(
                out,
                "[dialect-differential] {dialect}: total {} = identical {} + listed {}; unlisted {}; Java's refusals {}",
                self.statements,
                self.identical,
                self.deliberate,
                self.statements - self.identical - self.deliberate,
                self.ops.values().map(|c| c.refusals).sum::<usize>()
            );
        }
        let _ = writeln!(
            out,
            "[pass-audit] {dialect}: {} trees through the passes with the pre-scan and with every pass run: the same \
             tree or refusal, each pass left out doing nothing",
            self.audited
        );
        out
    }

    fn report(&self, dialect: &str) -> String {
        let mut out = String::new();
        let read: Vec<String> = self.read.iter().map(|(f, n)| format!("{n} of {f}")).collect();
        let _ = writeln!(
            out,
            "{dialect}: {} distinct statements (lines read: {}), {} identical, {} not (the SQL, the binds, the \
             regions and the raise sites compared exactly)",
            self.statements,
            read.join(", "),
            self.identical,
            self.statements - self.identical
        );
        let _ = writeln!(
            out,
            "of the identical statements, {} bind a parameter or have a region, {} raise; Java refused {:?}",
            self.statements_with_binds, self.statements_with_sites, self.refusals
        );
        let _ = writeln!(
            out,
            "{} statements the deliberate list names answer as it says ({} met of {} it names)",
            self.deliberate, self.listed_met, self.listed
        );
        let table = |out: &mut String, title: &str, rows: &BTreeMap<String, [usize; 4]>| {
            let _ = writeln!(
                out,
                "\n{title:<24} {:>9} {:>9} {:>9} {:>9}",
                "identical", "different", "refused", "accepted"
            );
            for (k, v) in rows {
                let _ = writeln!(out, "{k:<24} {:>9} {:>9} {:>9} {:>9}", v[0], v[1], v[2], v[3]);
            }
        };
        table(&mut out, "by op", &self.by_op);
        table(&mut out, "by MIR kind", &self.by_kind);
        let _ = writeln!(
            out,
            "\n(refused = Rust refused where Java rendered; accepted = Rust rendered where Java refused)"
        );
        let _ = writeln!(
            out,
            "\nmismatches by likely cause (the pass whose signature the first difference carries):"
        );
        let mut causes: Vec<_> = self.causes.iter().collect();
        causes.sort_by(|a, b| b.1.cmp(a.1));
        for (cause, n) in causes {
            let _ = writeln!(out, "  {n:>6}  {cause}");
        }
        let _ = writeln!(out, "\nthe first {} mismatches:", SHOWN.min(self.mismatches.len()));
        for m in self.mismatches.iter().take(SHOWN) {
            let _ = writeln!(out, "{}", m.short);
        }
        let _ = writeln!(out, "\nan example of each cause:");
        for (cause, examples) in &self.examples {
            let _ = writeln!(out, "-- {cause}");
            for e in examples.iter().take(2) {
                let _ = writeln!(out, "{e}");
            }
        }
        out
    }
}

fn compare_all(dialect: &'static str) -> Tally {
    let (entries, read) = distinct(dialect);
    let crashes = std::env::var_os("LITE_DIALECT_JAVA_CRASHES").is_some();
    compare_entries(dialect, entries, &Deliberate::load(), read, crashes)
}

/// The tally of `entries`, each held to Java's answer or to the list; `crashes`: the entries are Java's JDK crashes,
/// tallied by class too.
fn compare_entries(
    dialect: &str,
    entries: Vec<Entry>,
    deliberate: &Deliberate,
    read: BTreeMap<String, usize>,
    crashes: bool,
) -> Tally {
    let mut tally = Tally {
        read,
        listed: deliberate.listed(dialect),
        ..Tally::default()
    };
    for e in entries {
        compare(dialect, &e, deliberate, crashes, &mut tally);
    }
    tally
}

fn compare(dialect: &str, e: &Entry, deliberate: &Deliberate, crashes: bool, tally: &mut Tally) {
    let doc = parse_with_depth(&e.line, MAX_DEPTH).unwrap();
    let doc = doc.as_obj().unwrap();
    let at = &e.at;
    let op = doc.str("op").unwrap().to_owned();
    let kind = doc.str("kind").unwrap().to_owned();
    let config = doc.obj_or_null("config").unwrap();
    let mir = doc.get("mir").unwrap_or_else(|| panic!("{at}: no mir"));
    let java = java_answer(doc.obj("answer").unwrap_or_else(|e| panic!("{at}: {e}")));
    if let Answer::Throws { class, .. } = &java {
        *tally
            .refusals
            .entry(class.rsplit('.').next().unwrap_or(class).to_owned())
            .or_default() += 1;
    }
    // a configuration the seam refuses is answered by that refusal, as the JVM's shim would be
    let (rust, query) = match fresh(dialect, config) {
        Ok(d) => answer(d.as_ref(), &op, mir).unwrap_or_else(|e| panic!("{at}: {op} {kind}: unreadable MIR: {e}")),
        Err(refusal) => (text(Err(refusal)), None),
    };
    // the pre-scan's audit (stage S, S3 round 2; lite-dialect's src/kinds.rs): the passes of this statement's query
    // run once more with EVERY pass run, each pass the pipeline would leave out held to doing nothing
    if let Some(q) = &query
        && let Ok(d) = fresh(dialect, config)
    {
        audit_passes(at, d.as_ref(), q);
        tally.audited += 1;
    }
    tally.statements += 1;
    let count = tally.ops.entry(op.clone()).or_default();
    count.total += 1;
    if matches!(java, Answer::Throws { .. }) {
        count.refusals += 1;
    }
    // Java's JDK crashes: what Rust answers each with, by Java's class (2026-12-23, the SQL gate's item 2)
    if crashes && let Answer::Throws { class, .. } = &java {
        // Rust's answer: its refusal's class and how its message stands to Java's (`same`; `less-loader-clause`, the
        // JVM's "(... are in unnamed module of loader 'app')" that names the JVM that threw, SEAM.md section 6; or
        // `differs`), or ANSWERS where Rust renders what main's Java crashes on
        let rust_answer = match (&java, &rust) {
            (Answer::Throws { message: j, .. }, Answer::Throws { class, message: r }) => {
                let words = if j == r {
                    "same"
                } else if j.strip_prefix(r.as_str()).is_some_and(|rest| {
                    rest.starts_with(" (") && rest.ends_with("are in unnamed module of loader 'app')")
                }) {
                    "less-loader-clause"
                } else {
                    "differs"
                };
                format!("{class}\t{words}")
            }
            _ => "ANSWERS\t-".to_owned(),
        };
        *tally
            .crash_classes
            .entry((op.clone(), class.clone(), rust_answer))
            .or_default() += 1;
    }
    // a statement the deliberate list names: held to the list, never counted identical (2026-12-01)
    if let Some(listed) = deliberate.get(dialect, &e.line) {
        tally.listed_met += 1;
        if listed.holds(&java, &rust) {
            tally.deliberate += 1;
            tally.ops.entry(op.clone()).or_default().listed += 1;
            return;
        }
        let cause = "deliberate (the list's answers)";
        *tally.causes.entry(cause).or_default() += 1;
        let short = format!(
            "{at} {op} {kind} [{cause}: {}]: {}",
            listed.row,
            difference(&java, &rust, 100)
        );
        let full = format!(
            "{at} {op} {kind} [{cause}: {}]\n  java: {java:?}\n  rust: {rust:?}",
            listed.row
        );
        tally.mismatches.push(Mismatch { short, full });
        return;
    }
    let outcome = match (&java, &rust) {
        (Answer::Throws { .. }, Answer::Throws { .. })
        | (Answer::Text(_), Answer::Text(_))
        | (Answer::Null, Answer::Null)
        | (Answer::Statement { .. }, Answer::Statement { .. }) => {
            if java == rust {
                IDENTICAL
            } else {
                DIFFERENT
            }
        }
        (_, Answer::Throws { .. }) => REFUSED_WRONGLY,
        (Answer::Throws { .. }, _) => ACCEPTED_WRONGLY,
        _ => DIFFERENT,
    };
    tally.by_op.entry(op.clone()).or_default()[outcome] += 1;
    tally.by_kind.entry(kind.clone()).or_default()[outcome] += 1;
    if outcome == IDENTICAL {
        tally.identical += 1;
        tally.ops.entry(op.clone()).or_default().identical += 1;
        if let Answer::Statement { binds, regions, .. } = &java
            && (binds != "[]" || regions != "[]")
        {
            tally.statements_with_binds += 1;
        }
        if let Answer::Statement { sites, .. } = &java
            && sites != "[]"
        {
            tally.statements_with_sites += 1;
        }
        return;
    }
    let cause = cause(dialect, query.as_ref(), &java, &rust);
    *tally.causes.entry(cause).or_default() += 1;
    let short = format!("{at} {op} {kind} [{cause}]: {}", difference(&java, &rust, 100));
    let examples = tally.examples.entry(cause).or_default();
    if examples.len() < 2 {
        examples.push(short.clone());
    }
    let full = format!("{at} {op} {kind} [{cause}]\n  java: {java:?}\n  rust: {rust:?}");
    tally.mismatches.push(Mismatch { short, full });
}

fn java_answer(a: &Obj) -> Answer {
    if let Some(class) = a.get("throws") {
        return Answer::Throws {
            class: class.as_str().unwrap().to_owned(),
            message: a.str("message").unwrap().to_owned(),
        };
    }
    match a.get("ok").expect("an answer is ok or throws") {
        Node::Str(s) => Answer::Text(s.clone()),
        Node::Null => Answer::Null,
        Node::Obj(o) => Answer::Statement {
            sql: o.str("sql").unwrap().to_owned(),
            binds: o.str("binds").unwrap().to_owned(),
            regions: o.str("regions").unwrap().to_owned(),
            // main's raise sites (merged 2026-11-30); an answer frozen before them is a statement of none
            sites: o.str_or_null("sites").unwrap().unwrap_or("[]").to_owned(),
        },
        other => panic!("an ok answer neither text, null nor a statement: {other:?}"),
    }
}

/// Rust's answer for the op, and the query the passes would have seen (a DML statement's own, or its expressions in
/// a select; none for DDL and for text).
fn answer(d: &dyn SqlDialect, op: &str, mir: &Node) -> Result<(Answer, Option<SqlQuery>), lite_sql::Error> {
    let mir = mir.as_obj()?;
    Ok(match op {
        // (`raw`, a raw statement as the session ran it: gone 2026-12-08 with main's SqlDialect.raw, #153
        // `85546560c6`, the owner's ruling 54 -- a line that holds it is unknown below)
        // the facts a dialect's settings may move ([`facts_text`])
        "facts" => (Answer::Text(facts_text(d)), None),
        "query.render" => {
            let q = read_query(mir)?;
            (text(d.render(q.clone())), Some(q))
        }
        "query.renderStatement" => {
            let q = read_query(mir)?;
            (statement(d.render_statement(q.clone())), Some(q))
        }
        "ddl.render" => (text(d.render_ddl(&read_ddl(mir)?)), None),
        "dml.render" => {
            let dml = read_dml(mir)?;
            (text(d.render_dml(&dml)), dml_query(&dml))
        }
        "dml.renderStatement" => {
            let dml = read_dml(mir)?;
            (statement(d.render_dml_statement(&dml)), dml_query(&dml))
        }
        // main's deliver (the JSON pass, merged 2026-11-23): the source answered, as MirJson writes it
        "deliver" => (text(delivered(d, mir)?), None),
        // main's CsvLoad (A3, merged 2026-11-23): its record text
        "csvLoad" => (text(d.csv_load(&read_dml(mir)?).map(|l| l.to_string())), None),
        // main's SharedRelationsInPlace.all() (4c3a2cfbe, merged 2026-11-23), every dialect's: the query it rewrites,
        // as MirJson writes it
        "sharedRelationsInPlace" => (text(in_place(read_query(mir)?)), None),
        // main's AnsiSqlRenderer.passed (PassedTrees, the cast-and-case census's reader; the seam's `passed`, stage B):
        // the query after the dialect's render passes, as MirJson writes it
        "passed" => {
            let q = read_query(mir)?;
            (text(d.passed(q.clone()).map(|p| to_compact(&write_query(&p)))), Some(q))
        }
        other => panic!("unknown op {other}"),
    })
}

/// The facts a dialect's settings may move, as the arms' Java writes them (`rust/oracles/mir/ArmsD.java`'s `factsText`,
/// stage D's; stage B's `ArmsStyle.java` and stage C's `ArmsC.java`, retired 2026-12-08, wrote the same text): the
/// database settings (`{required=[NAME=VALUE, ...], readBack=...}` or `null`), then each session setup as Java's
/// `List.toString`.
fn facts_text(d: &dyn SqlDialect) -> String {
    let settings = match d.database_settings() {
        None => "null".to_owned(),
        Some(s) => format!(
            "{{required=[{}], readBack={}}}",
            s.required
                .iter()
                .map(|(n, v)| format!("{n}={v}"))
                .collect::<Vec<_>>()
                .join(", "),
            s.read_back
        ),
    };
    format!(
        "databaseSettings={settings}; sessionSetup=[{}]; testSessionSetup=[{}]",
        d.session_setup().join(", "),
        d.test_session_setup().join(", ")
    )
}

/// `q` with each shared relation written in place, as compact MirJson.
fn in_place(q: SqlQuery) -> Result<String, Refusal> {
    lite_dialect::shared_relations::SharedRelationsInPlace::all()
        .rewrite_root(q)
        .map(|q| to_compact(&write_query(&q)))
}

/// `deliver`'s input (`{"source", "elements", "boundBefore", "runValues"}`, the seam's `payload`) delivered by `d`: the
/// source it answers, as compact MirJson.
fn delivered(d: &dyn SqlDialect, p: &Obj) -> Result<Result<String, Refusal>, lite_sql::Error> {
    let SqlSource::SourceUrl(source) = read_source(p.obj("source")?)? else {
        panic!("a deliver input's source is a sourceUrl");
    };
    let elements = p
        .arr("elements")?
        .iter()
        .map(|n| n.as_str().map(str::to_owned))
        .collect::<Result<Vec<_>, _>>()?;
    Ok(
        DataPayload::new(source, elements, p.i64("boundBefore")?, p.bool("runValues")?)
            .and_then(|payload| d.deliver(&payload))
            .map(|src| to_compact(&write_source(&src))),
    )
}

/// What of a DML statement the passes see: its query, or its expressions as one select's.
fn dml_query(dml: &SqlDml) -> Option<SqlQuery> {
    let select = |exprs: Vec<SqlExpr>, r#where: Option<SqlExpr>| {
        SqlQuery::Select(Box::new(SqlSelect {
            projections: exprs
                .into_iter()
                .map(|expr| Projection {
                    expr,
                    alias: None,
                    out: None,
                })
                .collect(),
            distinct: false,
            from: SqlSource::Dual,
            r#where,
            group_by: Vec::new(),
            having: None,
            qualify: None,
            order_by: Vec::new(),
            limit: None,
            offset: None,
            outputs: Vec::new(),
        }))
    };
    match dml {
        SqlDml::CreateTempTableAs { query, .. }
        | SqlDml::CreateTableAs { query, .. }
        | SqlDml::InsertSelect { query, .. }
        | SqlDml::Merge { query, .. } => Some(query.clone()),
        SqlDml::Update {
            assignments, r#where, ..
        } => Some(select(
            assignments.iter().map(|a| a.value.clone()).collect(),
            r#where.clone(),
        )),
        SqlDml::DeleteWhere { r#where, .. } => Some(select(Vec::new(), r#where.clone())),
        SqlDml::InsertValues { rows, .. } => Some(select(rows.concat(), None)),
        SqlDml::InsertFromTable { .. } | SqlDml::DeleteAll { .. } | SqlDml::LoadCsv { .. } => None,
    }
}

fn text(r: Result<String, Refusal>) -> Answer {
    match r {
        Ok(s) => Answer::Text(s),
        Err(e) => Answer::Throws {
            class: e.class.to_owned(),
            message: e.message,
        },
    }
}

fn statement(r: Result<RenderedStatement, Refusal>) -> Answer {
    match r {
        Ok(s) => Answer::Statement {
            sql: s.sql,
            binds: list_text(&s.binds),
            regions: list_text(&s.regions),
            sites: list_text(&s.sites),
        },
        Err(e) => Answer::Throws {
            class: e.class.to_owned(),
            message: e.message,
        },
    }
}

/// An answer as one text: the SQL, or the refusal.
fn flat(a: &Answer) -> String {
    match a {
        Answer::Text(s) => s.clone(),
        Answer::Null => "NULL (no select)".to_owned(),
        Answer::Statement {
            sql,
            binds,
            regions,
            sites,
        } => format!("{sql} binds={binds} regions={regions} sites={sites}"),
        Answer::Throws { class, message } => format!("THROWS {class}: {message}"),
    }
}

/// The byte where two texts first differ.
fn first_difference(j: &str, r: &str) -> usize {
    let mut at = j
        .bytes()
        .zip(r.bytes())
        .position(|(a, b)| a != b)
        .unwrap_or(j.len().min(r.len()));
    while !j.is_char_boundary(at) || !r.is_char_boundary(at) {
        at -= 1;
    }
    at
}

/// Where two answers first differ, with the text around it in each.
fn difference(java: &Answer, rust: &Answer, width: usize) -> String {
    let (j, r) = (flat(java), flat(rust));
    let at = first_difference(&j, &r);
    format!(
        "at byte {at}\n    java: ...{}...\n    rust: ...{}...",
        around(&j, at, width),
        around(&r, at, width)
    )
}

fn around(s: &str, at: usize, width: usize) -> String {
    let mut from = at.saturating_sub(width / 2);
    while !s.is_char_boundary(from) {
        from -= 1;
    }
    let mut to = (at + width).min(s.len());
    while !s.is_char_boundary(to) {
        to += 1;
    }
    s[from..to].replace('\n', "\\n")
}

/// The likely cause of a mismatch: the pass whose signature the difference carries (the refusal Rust wrote in its
/// stead, or the text at the first difference), else the first pass, in the order the dialect runs its passes, whose
/// trigger the statement holds.
fn cause(dialect: &str, q: Option<&SqlQuery>, java: &Answer, rust: &Answer) -> &'static str {
    let mut t = Triggers::default();
    if let Some(q) = q {
        t.root(q);
        let _ = rewrite(&mut t, q.clone());
    }
    if let Answer::Throws { message, .. } = rust {
        if message.contains("fold reached a dialect without a fold encoding") {
            return "FoldToListReduce";
        }
        if message.contains("checked defects") || message.contains("checked child's value") {
            return "CheckedDefectsToLists";
        }
        if message.contains("collection membership") || message.contains("collection reduction") {
            return "CarrierStrategies";
        }
    }
    let (j, r) = (flat(java), flat(rust));
    let at = first_difference(&j, &r);
    let (before, java_rest, rust_rest) = (&j[..at], &j[at..], &r[at..]);
    let recent = &before[before.len().saturating_sub(300)..];
    let order: Vec<(bool, &'static str)> = if dialect == "DuckDb" {
        // SubstringClamp: a SUBSTRING start clamped to 1, a literal start replaced
        if java_rest.starts_with("greatest(")
            || (recent.contains("substr(") && rust_rest.starts_with(|c: char| c.is_ascii_digit() || c == '-'))
        {
            return if t.substring {
                "SubstringClamp"
            } else if t.float_canon {
                "FloatCanonText.Expansion, then SubstringClamp over the expansion's SUBSTRINGs"
            } else {
                "SubstringClamp (no SUBSTRING in the input)"
            };
        }
        if rust_rest.starts_with("QUANTILE_")
            || java_rest.starts_with("list_extract(list_")
            || java_rest.starts_with("-(list_extract")
        {
            return "QuantileOrder";
        }
        // a PIVOT's argument still qualified
        if before.contains("(PIVOT ")
            && rust_rest
                .split([' ', ')', ',', '('])
                .next()
                .is_some_and(|tok| tok.contains('.'))
        {
            return "UnqualifyPivotArgs";
        }
        if (rust_rest.starts_with('*') || rust_rest.contains(".*"))
            && java_rest[..java_rest.len().min(300)].contains(" AS JSON)")
        {
            return "VariantEgress";
        }
        if java_rest.starts_with("CAST(") && t.stored_reads {
            return "StoredReads";
        }
        vec![
            (
                t.float_print,
                "FloatPrintText.Expansion (later passes see the expansion)",
            ),
            (
                t.float_canon,
                "FloatCanonText.Expansion (later passes see the expansion)",
            ),
            (t.carrier, "CarrierStrategies"),
            (t.quantile, "QuantileOrder"),
            (t.pivot, "UnqualifyPivotArgs"),
            (t.fold, "FoldToListReduce"),
            (t.checked_defects, "CheckedDefectsToLists"),
            (t.substring, "SubstringClamp"),
            (t.constant_key, "ConstantKeysAsExpressions"),
            (t.outer_join_subquery, "OuterJoinSubqueryFilters"),
            (t.variant_egress, "VariantEgress"),
            (t.stored_reads, "StoredReads"),
        ]
    } else if dialect == "Postgres" {
        // Postgres's passes (Postgres.passes()), in their order
        if java_rest.starts_with("CAST(") && rust_rest.starts_with("CAST(") && recent.ends_with("SELECT ") {
            return "RootNumericTypes";
        }
        vec![
            (
                t.float_print,
                "FloatPrintText.Expansion (later passes see the expansion)",
            ),
            (
                t.float_canon,
                "FloatCanonText.Expansion (later passes see the expansion)",
            ),
            (t.carrier || t.pivot, "CarrierStrategies"),
            (t.star_except, "StarExceptToColumns"),
            (t.ordered_set_window, "WholePartitionOrderedSets"),
            (t.substring, "SubstringClamp"),
            (t.string_count, "StringCountsAsInt"),
            (t.avg, "AggregatesDeliverDouble"),
            (t.qualify, "QualifyToSubselect (by outputs)"),
            (t.constant_key, "ConstantKeysAsExpressions"),
            (t.stored_reads, "StoredReads"),
        ]
    } else if dialect == "SQLite" {
        // SQLite's passes (SQLite.passes()), in their order
        vec![
            (
                t.float_print,
                "FloatPrintText.Expansion (later passes see the expansion)",
            ),
            (
                t.float_canon,
                "FloatCanonText.Expansion, bound (later passes see the expansion)",
            ),
            (t.carrier || t.pivot, "CarrierStrategies"),
            (t.star_except, "StarExceptToColumns"),
            (t.substring, "SubstringClamp"),
            (t.ordered_set_window, "WholePartitionOrderedSets"),
            (t.lateral, "ExplosionMarkers"),
            (t.qualify, "QualifyToSubselect (by outputs)"),
            (t.constant_key, "ConstantKeysAsExpressions"),
            (t.stored_reads, "StoredReads"),
        ]
    } else if dialect == "Trino" {
        // Trino's passes (Trino.passes()), in their order
        if java_rest.starts_with("CAST(") && rust_rest.starts_with("CAST(") && recent.ends_with("SELECT ") {
            return "RootNumericTypes";
        }
        vec![
            (
                t.float_print,
                "FloatPrintText.Expansion (later passes see the expansion)",
            ),
            (
                t.float_canon,
                "FloatCanonText.Expansion (later passes see the expansion)",
            ),
            (t.pivot, "PivotAsGroupBy"),
            (t.as_of, "AsOfAsPick"),
            (t.star_except, "StarExceptToColumns"),
            (t.lateral, "ExplosionMarkers"),
            (t.checked_defects, "CheckedDefectsToLists"),
            (t.substring, "SubstringClamp"),
            (t.avg, "AggregatesDeliverDouble"),
            (t.qualify, "QualifyToSubselect (by outputs)"),
            (t.constant_key, "ConstantKeysAsExpressions"),
        ]
    } else if dialect == "Databricks" {
        // Databricks' passes (Databricks.passes()), in their order
        if java_rest.starts_with("CAST(") && rust_rest.starts_with("CAST(") && recent.ends_with("SELECT ") {
            return "RootNumericTypes";
        }
        vec![
            (
                t.float_print,
                "FloatPrintText.Expansion (later passes see the expansion)",
            ),
            (
                t.float_canon,
                "FloatCanonText.Expansion (later passes see the expansion)",
            ),
            (t.pivot, "UnqualifyPivotArgs"),
            (t.checked_defects, "CheckedDefectsToLists"),
            (t.substring, "SubstringClamp"),
            (t.avg, "AggregatesDeliverDouble"),
            (t.constant_key, "ConstantKeysAsExpressions"),
        ]
    } else if dialect == "ClickHouse" {
        // ClickHouse's passes (ClickHouse.passes()), in their order
        if java_rest.starts_with("CAST(") && rust_rest.starts_with("CAST(") && recent.ends_with("SELECT ") {
            return "RootNumericTypes";
        }
        vec![
            (
                t.float_print,
                "FloatPrintText.Expansion (later passes see the expansion)",
            ),
            (
                t.float_canon,
                "FloatCanonText.Expansion (later passes see the expansion)",
            ),
            (t.pivot, "PivotAsGroupBy"),
            (t.outer_join, "OuterJoinResidualsAsMatches"),
            (t.lateral, "ExplosionMarkers, then ArrayJoinColumnsNamed"),
            (t.checked_defects, "CheckedDefectsToLists"),
            (t.substring, "SubstringClamp"),
            (t.avg, "AggregatesDeliverDouble"),
            (t.constant_key, "ConstantKeysAsExpressions"),
        ]
    } else if dialect == "BigQuery" {
        // BigQuery's passes (BigQuery.passes()), in their order
        vec![
            (
                t.float_print,
                "FloatPrintText.Expansion, bound (later passes see the expansion)",
            ),
            (
                t.float_canon,
                "FloatCanonText.Expansion, bound (later passes see the expansion)",
            ),
            (t.carrier || t.pivot || t.as_of, "CarrierStrategies"),
            (t.fold, "FoldsAsRecursiveCtes"),
            (t.substring, "SubstringClamp"),
            (t.lateral, "ExplosionMarkers"),
            (t.avg, "AggregatesDeliverDouble"),
            (t.constant_key, "ConstantKeysAsExpressions"),
        ]
    } else if dialect == "Snowflake" {
        // Snowflake's passes (Snowflake.passes()), in their order
        if java_rest.starts_with("CAST(") && rust_rest.starts_with("CAST(") && recent.ends_with("SELECT ") {
            return "RootNumericTypes";
        }
        vec![
            (t.pivot, "Snowflake.PivotAsGroupBy"),
            (t.checked_defects, "CheckedDefectsToLists"),
            (t.substring, "SubstringClamp"),
            (t.lateral, "ExplosionMarkers"),
            (t.constant_key, "ConstantKeysAsExpressions"),
        ]
    } else if dialect == "MariaDb" || dialect == "MySql" {
        // MariaDB's passes (MariaDb.passes()), in their order; MySQL's adds WindowsComputedBelow last
        vec![
            (
                t.float_print,
                "FloatPrintText.Expansion (later passes see the expansion)",
            ),
            (t.carrier || t.pivot || t.as_of, "CarrierStrategies"),
            (t.star_except, "StarExceptToColumns"),
            (t.substring, "SubstringClamp"),
            (t.lateral, "ExplosionMarkers"),
            (t.qualify, "QualifyToSubselect (by outputs)"),
            (t.window_aggregate, "WindowAggregatesAsCorrelated"),
            (t.constant_key, "ConstantKeysAsExpressions"),
            (dialect == "MySql" && t.window, "WindowsComputedBelow"),
            (t.stored_reads, "StoredReads"),
        ]
    } else if dialect == "MongoDb" {
        // MongoDB's one pass (MongoDb.passes()): the carrier strategies under native lists
        vec![
            (
                t.float_print,
                "FloatPrintText.Expansion (later passes see the expansion)",
            ),
            (
                t.float_canon,
                "FloatCanonText.Expansion (later passes see the expansion)",
            ),
            (t.carrier || t.pivot, "CarrierStrategies"),
            (t.stored_reads, "StoredReads"),
        ]
    } else {
        // the H2 family's passes (H2.passes()): a cast to DOUBLE over AVG, a reference re-spelled by its source
        if java_rest.starts_with("CAST(AVG(") || rust_rest.starts_with("CAST(AVG(") {
            return "AggregatesDeliverDouble";
        }
        if recent.ends_with('.') && (java_rest.starts_with('"') != rust_rest.starts_with('"')) {
            return "SourceSpelling";
        }
        vec![
            (
                t.float_print,
                "FloatPrintText.Expansion (later passes see the expansion)",
            ),
            (
                t.float_canon,
                "FloatCanonText.Expansion (later passes see the expansion)",
            ),
            (t.carrier || t.pivot, "CarrierStrategies"),
            (t.lateral, "ConstantLateralsAsRows or LateralExplodeToUnion"),
            (t.avg, "AggregatesDeliverDouble"),
            (t.stored_reads, "StoredReads"),
        ]
    };
    if let Some((_, name)) = order.iter().find(|(hit, _)| *hit) {
        return name;
    }
    match rust {
        Answer::Throws { .. } => "unexplained refusal",
        _ => "unexplained text difference",
    }
}

/// The passes' triggers a statement holds, found by the shared walk.
#[derive(Default)]
struct Triggers {
    float_print: bool,
    float_canon: bool,
    carrier: bool,
    quantile: bool,
    pivot: bool,
    fold: bool,
    checked_defects: bool,
    substring: bool,
    constant_key: bool,
    outer_join_subquery: bool,
    variant_egress: bool,
    stored_reads: bool,
    lateral: bool,
    avg: bool,
    star_except: bool,
    ordered_set_window: bool,
    string_count: bool,
    qualify: bool,
    as_of: bool,
    outer_join: bool,
    /// a window call (MySQL's WindowsComputedBelow)
    window: bool,
    /// a windowed STRING_AGG (MariaDB's WindowAggregatesAsCorrelated)
    window_aggregate: bool,
}

impl Triggers {
    /// The root-only triggers: a star (or an empty projection list) at a root select over a stored Variant column.
    fn root(&mut self, q: &SqlQuery) {
        match q {
            SqlQuery::Select(s) => self.root_select(s),
            SqlQuery::Union(u) => u.branches.iter().for_each(|b| self.root(b)),
            SqlQuery::With(w) => self.root(&w.body),
        }
    }

    fn root_select(&mut self, s: &SqlSelect) {
        let starred = s.projections.is_empty()
            || s.projections
                .iter()
                .any(|p| matches!(p.expr, SqlExpr::Star { .. } | SqlExpr::StarExcept { .. }));
        if starred && holds_variant(&s.from) {
            self.variant_egress = true;
        }
    }
}

fn holds_variant(s: &SqlSource) -> bool {
    let variant = |outputs: &[lite_sql::OutputCol]| {
        outputs.iter().any(|o| {
            matches!(o.origin, Origin::Physical | Origin::PhysicalQuoted) && o.r#type == SqlType::Scalar(Scalar::Json)
        })
    };
    match s {
        SqlSource::Table { outputs, .. } => variant(outputs),
        SqlSource::Join { left, right, .. } => holds_variant(left) || holds_variant(right),
        SqlSource::Subselect { inner, .. } => match inner.as_ref() {
            SqlQuery::Select(s) => variant(&s.outputs),
            _ => false,
        },
        _ => false,
    }
}

fn holds_scalar_subquery(e: &SqlExpr) -> bool {
    struct Find(bool);
    impl SqlRewriter for Find {
        fn name(&self) -> &'static str {
            "find"
        }
        fn expr(&mut self, e: &mut SqlExpr) -> Result<bool, Refusal> {
            lite_dialect::rewriter::expr_owned(e, |e| {
                self.0 |= matches!(e, SqlExpr::ScalarSubquery { .. });
                Ok(Rw::Same(e))
            })
        }
    }
    let mut f = Find(false);
    let _ = lite_dialect::rewriter::rewrite_expr(&mut f, e.clone());
    f.0
}

impl SqlRewriter for Triggers {
    fn name(&self) -> &'static str {
        "triggers"
    }

    fn select(&mut self, s: &mut SqlQuery) -> Result<bool, Refusal> {
        lite_dialect::rewriter::select_owned(s, |s| {
            if s.group_by.iter().any(|k| matches!(k, SqlExpr::IntLit { .. })) {
                self.constant_key = true;
            }
            if s.qualify.is_some() {
                self.qualify = true;
            }
            Ok(Rw::Same(SqlQuery::Select(Box::new(s))))
        })
    }

    fn source(&mut self, s: &mut SqlSource) -> Result<bool, Refusal> {
        lite_dialect::rewriter::source_owned(s, |s| {
            match &s {
                SqlSource::Pivot { .. } => self.pivot = true,
                SqlSource::Join {
                    kind: JoinKind::AsofLeft,
                    ..
                } => self.as_of = true,
                SqlSource::Join {
                    kind: JoinKind::Left,
                    on: Some(on),
                    ..
                } if holds_scalar_subquery(on) => {
                    self.outer_join_subquery = true;
                }
                SqlSource::Join {
                    kind: JoinKind::Left,
                    on: Some(_),
                    ..
                } => self.outer_join = true,
                SqlSource::Join {
                    kind: JoinKind::LeftLateral | JoinKind::CrossLateral,
                    ..
                } => self.lateral = true,
                SqlSource::Table { stored_types, .. }
                    if stored_types.iter().any(|(_, t)| {
                        matches!(
                            t,
                            ColumnType::Plain {
                                kind: ColumnKind::Other | ColumnKind::Distinct
                            }
                        )
                    }) =>
                {
                    self.stored_reads = true;
                }
                _ => {}
            }
            Ok(Rw::Same(s))
        })
    }

    fn expr(&mut self, e: &mut SqlExpr) -> Result<bool, Refusal> {
        lite_dialect::rewriter::expr_owned(e, |e| {
            match &e {
                // (FLOAT_CANON: gone on main, `8a718b128`, merged 2026-11-30, and FLOAT_SHORTEST_TEXT, `3a77e88968`, merged
                // 2026-12-02 -- no input holds either)
                SqlExpr::Call {
                    r#fn: SqlFn::Substring, ..
                } => self.substring = true,
                SqlExpr::Membership { .. }
                | SqlExpr::ReduceCollection { .. }
                | SqlExpr::CompactList { .. }
                | SqlExpr::CheckedOne { .. }
                | SqlExpr::Call {
                    r#fn: SqlFn::Unnest | SqlFn::ListFilter,
                    ..
                } => self.carrier = true,
                SqlExpr::Reducer(r) if matches!(r.r#fn, AggFn::QuantileCont | AggFn::QuantileDisc) => {
                    self.quantile = true
                }
                SqlExpr::Reducer(r) if r.r#fn == AggFn::Avg => self.avg = true,
                SqlExpr::WindowCall { r#fn, .. }
                    if matches!(r#fn.as_ref(), lite_sql::SqlAgg::Reducer(r)
                    if matches!(r.r#fn, AggFn::QuantileCont | AggFn::QuantileDisc)) =>
                {
                    self.quantile = true;
                }
                SqlExpr::FoldCall { .. } => self.fold = true,
                SqlExpr::CheckedDefects { .. } | SqlExpr::CheckedChildValue { .. } => self.checked_defects = true,
                SqlExpr::StarExcept { .. } => self.star_except = true,
                SqlExpr::Call {
                    r#fn: SqlFn::Left | SqlFn::Right | SqlFn::RepeatStr | SqlFn::Lpad | SqlFn::Rpad | SqlFn::Chr,
                    ..
                } => self.string_count = true,
                _ => {}
            }
            if let SqlExpr::WindowCall { r#fn, .. } = &e
                && matches!(r#fn.as_ref(), lite_sql::SqlAgg::Reducer(r)
                if matches!(r.r#fn, AggFn::Median | AggFn::Mode | AggFn::QuantileCont | AggFn::QuantileDisc))
            {
                self.ordered_set_window = true;
            }
            if let SqlExpr::WindowCall { r#fn, .. } = &e {
                self.window = true;
                if matches!(r#fn.as_ref(), lite_sql::SqlAgg::Reducer(r) if r.r#fn == AggFn::StringAgg) {
                    self.window_aggregate = true;
                }
            }
            let _ = TypeFact::Unknown;
            Ok(Rw::Same(e))
        })
    }
}

// ==================================================================
// The exact assertion's own checks (no oracle needed): what must be red is red
// ==================================================================

/// One statement of the oracles (mir-dump.jsonl's), as Java froze it.
#[cfg(test)]
const SAMPLE: &str = r#"{"dialect":"DuckDb","config":null,"fresh":true,"op":"query.render","kind":"SqlSelect","mir":{"_type":"select","projections":[],"distinct":false,"from":{"_type":"join","left":{"_type":"table","name":"T_PERSON","alias":"t0","outputs":[],"call":false,"storedTypes":{},"quoting":{"schema":false,"table":false}},"right":{"_type":"table","name":"T_FIRM","alias":"t1","outputs":[],"call":false,"storedTypes":{},"quoting":{"schema":false,"table":false}},"kind":"CROSS","on":null,"outputs":[]},"where":null,"groupBy":[],"orderBy":[],"limit":null,"outputs":[]},"answer":{"ok":"SELECT *\nFROM T_PERSON AS t0\nCROSS JOIN T_FIRM AS t1"}}"#;

/// The sample's answer as Rust gives it, and one moved (a planted difference).
#[cfg(test)]
const SAMPLE_ANSWER: &str = "SELECT *\nFROM T_PERSON AS t0\nCROSS JOIN T_FIRM AS t1";
#[cfg(test)]
const MOVED_ANSWER: &str = "SELECT *\nFROM T_PERSON AS t0\nCROSS JOIN  T_FIRM AS t1";

#[cfg(test)]
fn sample(line: &str, list: &str, crashes: bool) -> Tally {
    let deliberate = Deliberate::parse("the test's list", list).unwrap();
    let entry = Entry {
        at: "sample:1".to_owned(),
        line: line.to_owned(),
    };
    let mut tally = compare_entries("DuckDb", vec![entry], &deliberate, BTreeMap::new(), crashes);
    tally.listed = deliberate.listed("DuckDb");
    tally
}

/// The sample with its frozen answer moved to `MOVED_ANSWER`: a planted difference.
#[cfg(test)]
fn moved() -> String {
    let moved = SAMPLE.replace("CROSS JOIN T_FIRM AS t1\"}}", "CROSS JOIN  T_FIRM AS t1\"}}");
    assert_ne!(moved, SAMPLE);
    moved
}

/// A deliberate list's row for the sample: Rust's answer, and main's two.
#[cfg(test)]
fn row(rust: &str, java: [&str; 2]) -> String {
    let h = |answer: &str| format!("{:016x}", fnv(&format!("text\0{answer}")));
    format!(
        "DuckDb\tquery.render\tnull\t{:016x}\tS0\t{}\t{},{}\n",
        fnv(raw_mir(SAMPLE)),
        h(rust),
        h(java[0]),
        h(java[1])
    )
}

#[test]
fn an_identical_statement_is_green_and_a_moved_answer_is_red() {
    let counts = "# dialect\top\ttotal\tidentical\tlisted\trefusals\nDuckDb\tquery.render\t1\t1\t0\t0\nH2\tquery.render\t9\t9\t0\t0\n";
    let green = sample(SAMPLE, "", false);
    assert_eq!(verdict("DuckDb", &green, 1, true, Some(counts)), Ok(()));
    assert!(
        green
            .counts_text("DuckDb", false)
            .contains("total 1 = identical 1 + listed 0; unlisted 0")
    );
    // a planted moved answer: unlisted, red with or without the committed counts
    let red = sample(&moved(), "", false);
    for counts in [None, Some(counts)] {
        let why = verdict("DuckDb", &red, 0, true, counts).unwrap_err();
        assert!(
            why.contains("1 of 1 statements differ from Java's and are not listed"),
            "{why}"
        );
        assert!(why.contains("query.render: 1 of 1"), "{why}");
    }
    // the committed counts hold the totals: an oracle that drops out, or one that grows, is red
    for other in [
        "DuckDb\tquery.render\t2\t2\t0\t0\n",
        "DuckDb\tquery.render\t1\t1\t0\t1\n",
        "DuckDb\tddl.render\t1\t1\t0\t0\n",
        "",
    ] {
        let why = verdict("DuckDb", &green, 1, true, Some(other)).unwrap_err();
        assert!(why.contains("the counts are not the committed ones"), "{why}");
    }
    // and the floor is the count, no longer a lower bound
    let why = verdict("DuckDb", &green, 0, true, Some(counts)).unwrap_err();
    assert!(why.contains("the floor is the count"), "{why}");
    assert!(
        verdict("DuckDb", &green, 2, true, None)
            .unwrap_err()
            .contains("below the floor")
    );
}

#[test]
fn a_listed_statement_is_held_to_its_row_and_a_stale_row_is_red() {
    // listed: Rust's answer is one of main's two and the frozen one is the other -- never identical, counted apart
    let list = row(SAMPLE_ANSWER, [SAMPLE_ANSWER, MOVED_ANSWER]);
    let counts = "DuckDb\tquery.render\t1\t0\t1\t0\n";
    let listed = sample(&moved(), &list, false);
    assert_eq!(verdict("DuckDb", &listed, 0, true, Some(counts)), Ok(()));
    assert!(
        listed
            .counts_text("DuckDb", false)
            .contains("total 1 = identical 0 + listed 1; unlisted 0")
    );
    // the frozen answer may be Rust's own (main's tie falls either way run to run, S1113): still the row's, not identical
    assert_eq!(
        verdict("DuckDb", &sample(SAMPLE, &list, false), 0, true, Some(counts)),
        Ok(())
    );
    // a row whose statement answers otherwise than it says (the frozen answer neither of the two)
    let neither = row(SAMPLE_ANSWER, [SAMPLE_ANSWER, "SELECT 1"]);
    let why = verdict("DuckDb", &sample(&moved(), &neither, false), 0, true, None).unwrap_err();
    assert!(why.contains("does not answer as it says"), "{why}");
    // a row that no longer differs: main's two answers are one, or Rust's is neither of them
    for stale in [
        row(SAMPLE_ANSWER, [SAMPLE_ANSWER, SAMPLE_ANSWER]),
        row("SELECT 1", [SAMPLE_ANSWER, MOVED_ANSWER]),
    ] {
        let why = Deliberate::parse("the test's list", &stale).err().unwrap();
        assert!(why.contains("a stale row"), "{why}");
    }
    // a row for a statement the oracles do not hold
    let absent = list.replace("query.render", "query.renderStatement");
    let why = verdict("DuckDb", &sample(SAMPLE, &absent, false), 1, true, None).unwrap_err();
    assert!(why.contains("names statements the oracles do not hold"), "{why}");
    // a row listed twice
    assert!(
        Deliberate::parse("the test's list", &format!("{list}{list}"))
            .err()
            .unwrap()
            .contains("listed twice")
    );
}

#[test]
fn javas_crashes_are_held_to_the_committed_classes() {
    let crash = SAMPLE.replace(
        "\"answer\":{\"ok\":\"SELECT *\\nFROM T_PERSON AS t0\\nCROSS JOIN T_FIRM AS t1\"}}",
        "\"answer\":{\"throws\":\"java.lang.NullPointerException\",\"message\":\"x\"}}",
    );
    assert_ne!(crash, SAMPLE);
    let tally = sample(&crash, "", true);
    let row = "error-only\tcrash-to-error\tDuckDb\tquery.render\tjava.lang.NullPointerException\tANSWERS\t-\t1\n";
    assert_eq!(tally.counts_rows("DuckDb", true), row);
    let other = "error-only\tcrash-to-error\tH2\tquery.render\tjava.lang.NullPointerException\tANSWERS\t-\t7\n";
    assert_eq!(
        crash_verdict("DuckDb", &tally, Some(&format!("# a comment\n{row}{other}"))),
        Ok(())
    );
    assert_eq!(crash_verdict("DuckDb", &tally, None), Ok(()));
    for committed in [
        other,
        "",
        &row.replace("ANSWERS\t-", "java.lang.NullPointerException\tsame"),
    ] {
        let why = crash_verdict("DuckDb", &tally, Some(committed)).unwrap_err();
        assert!(why.contains("not answered as the committed list says"), "{why}");
    }
}

// ==================================================================
// The seam held to the renderer it dispatches to
// ==================================================================

/// The seam (`lite_dialect::dispatch`, the path `lite-ffi`'s `lite_dialect` takes) answering every op of the
/// dialect's statements exactly as a fresh dialect called directly answers it: the same JSON text (the SQL as a JSON
/// string, a statement in `SEAM.md`'s form), a statement read back from its JSON equal to the direct one (record for
/// record) and its binds, regions and raise sites Java's record text, a refusal the same class and message. Each
/// `query.render` line is also asked for `query.renderInline`. A `facts` line (the style arms') is not asked: the seam's
/// facts are its JSON, which the shim reads (`src/seam/tests.rs`).
fn the_seam_answers_as_the_renderer_does(dialect: &'static str) {
    let tally = on_a_big_stack(move || seam_all(dialect));
    let mut report = String::new();
    let _ = writeln!(
        report,
        "seam: {} {dialect} ops (and {} inline renders) dispatched, {} answered as the renderer does, {} statements \
         read back from JSON equal and Java's record text, {} refusals",
        tally.ops, tally.inline, tally.same, tally.statements, tally.refusals
    );
    for (op, n) in &tally.by_op {
        let _ = writeln!(report, "  {op:<24} {n:>6}");
    }
    for d in tally.different.iter().take(SHOWN) {
        let _ = writeln!(report, "{d}");
    }
    eprintln!("{report}");
    if let Ok(dir) = std::env::var("LITE_DIALECT_MISMATCHES") {
        let out = format!("{dir}/seam-{dialect}.txt");
        std::fs::write(&out, tally.different.join("\n")).unwrap_or_else(|e| panic!("{out}: {e}"));
    }
    assert!(tally.ops > 0, "the oracles hold no {dialect} statement");
    assert!(
        tally.different.is_empty(),
        "{} answers differ:\n{report}",
        tally.different.len()
    );
    assert_eq!(tally.same, tally.ops + tally.inline);
}

#[derive(Default)]
struct SeamTally {
    ops: usize,
    inline: usize,
    same: usize,
    statements: usize,
    refusals: usize,
    by_op: BTreeMap<String, usize>,
    different: Vec<String>,
}

fn seam_all(dialect: &str) -> SeamTally {
    let (entries, _) = distinct(dialect);
    let deliberate = Deliberate::load();
    let mut tally = SeamTally::default();
    for e in entries {
        let doc = parse_with_depth(&e.line, MAX_DEPTH).unwrap();
        let doc = doc.as_obj().unwrap();
        let op = doc.str("op").unwrap();
        let config = doc.obj_or_null("config").unwrap();
        let mir = doc.get("mir").unwrap();
        if op == "facts" {
            // the seam's facts are its JSON (the shim's reading, seam/tests.rs); the differential holds the dialect's
            continue;
        }
        let java = java_answer(doc.obj("answer").unwrap());
        tally.ops += 1;
        *tally.by_op.entry(op.to_owned()).or_default() += 1;
        let spec = spec(dialect, config);
        let raw = raw_mir(&e.line);
        // a statement the deliberate list names: its Java record text is the dialect test's to hold, by the list
        let java = deliberate.get(dialect, &e.line).is_none().then_some(&java);
        seam_one(&e.at, &spec, op, (mir, raw), java, &mut tally);
        if op == "query.render" {
            tally.inline += 1;
            seam_one(&e.at, &spec, "query.renderInline", (mir, raw), None, &mut tally);
        }
    }
    tally
}

/// The seam's argument key of an op's input.
fn input_key_of(op: &str) -> &'static str {
    match op {
        "query.render" | "query.renderInline" | "query.renderStatement" | "sharedRelationsInPlace" | "passed" => {
            "query"
        }
        "ddl.render" => "ddl",
        "dml.render" | "dml.renderStatement" => "dml",
        "deliver" => "payload",
        "csvLoad" => "load",
        other => panic!("unknown op {other}"),
    }
}

/// One op through the seam and directly, its input the MirJson (read, and as the text Java wrote); `java` the JVM's
/// answer, to hold a statement's record text to.
fn seam_one(at: &str, spec: &str, op: &str, input: (&Node, &str), java: Option<&Answer>, tally: &mut SeamTally) {
    let (mir, raw) = input;
    let args = format!("{{\"{}\":{raw}}}", input_key_of(op));
    let seam = dispatch(spec, op, &args);
    // a spec the seam refuses (a frozen style, ruling 54): the direct path is refused by the same words
    let direct: Result<Direct, Refusal> = match open(spec) {
        Err(refusal) => Err(refusal),
        Ok(d) => direct(d.as_ref(), op, mir.as_obj().unwrap()),
    };
    let differs = match (&seam, &direct) {
        (Err(s), Err(r)) => {
            tally.refusals += 1;
            (s.class != r.class || s.message != r.message).then(|| format!("refused {s} / {r}"))
        }
        (Ok(json), Ok(Direct::Text(sql))) => {
            (*json != to_compact(&Node::Str(sql.clone()))).then(|| format!("seam {json}\n    direct {sql:?}"))
        }
        (Ok(json), Ok(Direct::Json(text))) => (json != text).then(|| format!("seam {json}\n    direct {text}")),
        (Ok(json), Ok(Direct::Statement(st))) => {
            let doc = parse_with_depth(json, MAX_DEPTH).unwrap_or_else(|e| panic!("{at}: the seam's JSON: {e}"));
            let back = read_statement(doc.as_obj().unwrap()).unwrap_or_else(|r| panic!("{at}: {r}"));
            let javas = match java {
                Some(Answer::Statement {
                    sql,
                    binds,
                    regions,
                    sites,
                }) => {
                    *sql == back.sql
                        && *binds == list_text(&back.binds)
                        && *regions == list_text(&back.regions)
                        && *sites == list_text(&back.sites)
                }
                _ => true,
            };
            let written = *json == to_compact(&statement_json(st));
            if written && back == *st && javas {
                tally.statements += 1;
                None
            } else {
                // which check failed: the seam's JSON, its reading back, or Java's record text (the dialect's own
                // difference from Java, which the dialect test counts)
                let failed = [(!written, "written"), (back != *st, "read back"), (!javas, "java")]
                    .iter()
                    .filter(|(f, _)| *f)
                    .map(|(_, n)| *n)
                    .collect::<Vec<_>>()
                    .join(", ");
                Some(format!("[{failed}] seam {json}\n    direct {st:?}\n    java {java:?}"))
            }
        }
        (s, r) => Some(format!("seam {s:?}\n    direct {:?}", r.as_ref().map(|_| "an answer"))),
    };
    match differs {
        None => tally.same += 1,
        Some(d) => tally.different.push(format!("{at} {op}: {d}")),
    }
}

/// One op answered by a fresh dialect called directly, its input the MirJson read.
fn direct(d: &dyn SqlDialect, op: &str, mir: &Obj) -> Result<Direct, Refusal> {
    match op {
        "query.render" => d.render(read_query(mir).unwrap()).map(Direct::Text),
        "query.renderInline" => d.render_inline(read_query(mir).unwrap()).map(Direct::Text),
        "query.renderStatement" => d.render_statement(read_query(mir).unwrap()).map(Direct::Statement),
        "ddl.render" => d.render_ddl(&read_ddl(mir).unwrap()).map(Direct::Text),
        "dml.render" => d.render_dml(&read_dml(mir).unwrap()).map(Direct::Text),
        "dml.renderStatement" => d.render_dml_statement(&read_dml(mir).unwrap()).map(Direct::Statement),
        "deliver" => delivered(d, mir).unwrap().map(Direct::Json),
        "sharedRelationsInPlace" => in_place(read_query(mir).unwrap()).map(Direct::Json),
        "passed" => d
            .passed(read_query(mir).unwrap())
            .map(|p| Direct::Json(to_compact(&write_query(&p)))),
        "csvLoad" => d.csv_load(&read_dml(mir).unwrap()).map(|l| {
            let texts = |v: &[String]| Node::Arr(v.iter().cloned().map(Node::Str).collect());
            let mut o = Obj::new();
            o.insert("statements", texts(&l.statements));
            o.insert("after", texts(&l.after));
            o.insert("sites", sites_json(&l.sites));
            Direct::Json(to_compact(&Node::Obj(o)))
        }),
        other => panic!("unknown op {other}"),
    }
}

/// The direct renderer's answer.
enum Direct {
    Text(String),
    /// an answer the seam writes as JSON itself (a delivered source's MirJson)
    Json(String),
    Statement(RenderedStatement),
}

// ==================================================================
// The typing rules held to Java's own facts
// ==================================================================

/// Java's `SqlTyping` as `lite_dialect::typing` ports it, held to the facts Java's constructors stored: every node of
/// every distinct statement of the oracles (every dialect's: one tree), its fact recomputed from its children's and
/// compared with the one MirJson carries; a projection frame's outputs rebuilt from its projections, a union's labels
/// reconciled, a join's delivered columns, each compared with Java's. A leaf the builder supplies (a column, a lambda,
/// a parameter, a key cell) has no rule; an array literal or a field read whose children prove no type keeps the one
/// it was given.
#[test]
#[ignore = "reads the JVM's oracles named by LITE_ORACLES"]
fn typing_reproduces_javas_facts() {
    let facts = on_a_big_stack(check_all_facts);
    let mut report = String::new();
    let _ = writeln!(
        report,
        "typing: {} distinct statements, {} facts checked",
        facts.statements, facts.checked
    );
    for (kind, [checked, wrong]) in &facts.by_kind {
        let _ = writeln!(report, "  {kind:<28} {checked:>9} checked {wrong:>6} different");
    }
    for e in facts.examples.iter().take(SHOWN) {
        let _ = writeln!(report, "{e}");
    }
    eprintln!("{report}");
    let wrong: usize = facts.by_kind.values().map(|v| v[1]).sum();
    assert!(facts.checked > 0, "the oracles hold no statement");
    assert_eq!(wrong, 0, "{wrong} facts differ from Java's");
}

#[derive(Default)]
struct Facts {
    statements: usize,
    checked: usize,
    /// node kind -> [checked, different]
    by_kind: BTreeMap<String, [usize; 2]>,
    examples: Vec<String>,
}

impl Facts {
    fn check<T: PartialEq + std::fmt::Debug>(&mut self, at: &str, kind: &str, computed: T, stored: &T) {
        self.checked += 1;
        let tally = self.by_kind.entry(kind.to_owned()).or_default();
        tally[0] += 1;
        if computed != *stored {
            tally[1] += 1;
            if self.examples.len() < SHOWN {
                self.examples
                    .push(format!("{at} {kind}:\n    java: {stored:?}\n    rust: {computed:?}"));
            }
        }
    }
}

/// The ops whose MirJson is a query or a DML statement.
fn holds_a_query(op: &str) -> bool {
    op.starts_with("query.") || op.starts_with("dml.")
}

fn check_all_facts() -> Facts {
    let keep = |line: &str| {
        let op = line
            .find(",\"op\":\"")
            .map(|at| &line[at + 7..])
            .and_then(|rest| rest.split('"').next());
        op.is_some_and(holds_a_query)
    };
    let mut facts = Facts::default();
    // one tree whichever dialect rendered it: distinct by the MirJson alone
    let mut seen = HashSet::new();
    each_line(&keep, &mut |at, line| {
        if !seen.insert(hash(&[raw_mir(&line)])) {
            return;
        }
        let doc = parse_with_depth(&line, MAX_DEPTH).unwrap_or_else(|e| panic!("{at}: unparsable: {e}"));
        let doc = doc.as_obj().unwrap();
        let mir = doc.obj("mir").unwrap();
        let query = if doc.str("op").unwrap().starts_with("dml.") {
            read_dml(mir).ok().and_then(|d| dml_query(&d))
        } else {
            read_query(mir).ok()
        };
        if let Some(q) = query {
            facts.statements += 1;
            query_facts(&at, &q, &mut facts);
        }
    });
    facts
}

fn query_facts(at: &str, q: &SqlQuery, f: &mut Facts) {
    use lite_dialect::typing;
    match q {
        SqlQuery::Select(s) => {
            for p in &s.projections {
                if let Some(out) = &p.out {
                    let normalized = matches!(out.origin, Origin::Derived | Origin::PerKey);
                    f.check(at, "Projection.out origin", normalized, &true);
                }
                expr_facts(at, &p.expr, f);
            }
            source_facts(at, &s.from, f);
            s.r#where
                .iter()
                .chain(&s.group_by)
                .chain(&s.having)
                .chain(&s.qualify)
                .for_each(|e| expr_facts(at, e, f));
            s.order_by.iter().for_each(|k| expr_facts(at, &k.expr, f));
            if !s.projections.is_empty() {
                f.check(
                    at,
                    "SqlSelect.outputs",
                    typing::outputs_from(s).ok(),
                    &Some(s.outputs.clone()),
                );
            } else if let (SqlSource::Join { .. }, Some(w)) = (&s.from, &s.r#where)
                && !s.outputs.is_empty()
            {
                let neutralized = typing::where_pad_neutralized(&s.from, w, s.outputs.clone());
                f.check(at, "SqlSelect.outputs (star)", neutralized, &s.outputs);
            }
        }
        SqlQuery::Union(u) => {
            u.branches.iter().for_each(|b| query_facts(at, b, f));
            let reconciled = typing::reconcile_union_labels(&u.branches, u.outputs.clone());
            f.check(at, "SqlUnion.outputs", reconciled, &u.outputs);
        }
        SqlQuery::With(w) => {
            w.ctes.iter().for_each(|c| query_facts(at, &c.query, f));
            query_facts(at, &w.body, f);
        }
    }
}

fn source_facts(at: &str, s: &SqlSource, f: &mut Facts) {
    use lite_dialect::typing;
    match s {
        SqlSource::Subselect { inner, .. } => query_facts(at, inner, f),
        SqlSource::Values { rows, .. } => rows.iter().flatten().for_each(|e| expr_facts(at, e, f)),
        SqlSource::Join {
            left,
            right,
            kind,
            on,
            outputs,
        } => {
            source_facts(at, left, f);
            source_facts(at, right, f);
            on.iter().for_each(|e| expr_facts(at, e, f));
            f.check(at, "Join.outputs", typing::join_delivered(left, right, *kind), outputs);
        }
        SqlSource::Pivot {
            source,
            on,
            r#in,
            named,
            usings,
            ..
        } => {
            source_facts(at, source, f);
            on.iter().chain(r#in).chain(named).for_each(|e| expr_facts(at, e, f));
            usings
                .iter()
                .for_each(|u| expr_facts(at, &SqlExpr::Reducer(u.agg.clone()), f));
        }
        _ => {}
    }
}

fn expr_facts(at: &str, e: &SqlExpr, f: &mut Facts) {
    use lite_dialect::typing::{self, scalar};
    // the subqueries a node holds, and a window function's arguments, which `children` leaves out
    match e {
        SqlExpr::Exists { subquery, .. }
        | SqlExpr::ScalarSubquery { subquery, .. }
        | SqlExpr::InSubquery { subquery, .. }
        | SqlExpr::Quantified { subquery, .. } => query_facts(at, subquery, f),
        SqlExpr::WindowCall { r#fn, .. } => match r#fn.as_ref() {
            lite_sql::SqlAgg::RankingFn { args, .. } | lite_sql::SqlAgg::ValueFn { args, .. } => {
                args.iter().for_each(|a| expr_facts(at, a, f))
            }
            lite_sql::SqlAgg::Reducer(_) => {}
        },
        _ => {}
    }
    // `each_child` is `children` with no list made: the same children in the same order, on every node of the corpus
    // (a child of the node's own is the same node, by its address; one made for the call is the same text -- a
    // literal NaN is not equal to itself, so equality is not asked)
    let listed = typing::children(e);
    let mut walked = 0usize;
    let mut same = true;
    let _ = typing::each_child(e, |c| {
        same &= match listed.get(walked) {
            Some(std::borrow::Cow::Borrowed(l)) => lite_base::identity::same(l, &c),
            Some(std::borrow::Cow::Owned(l)) => format!("{l:?}") == format!("{c:?}"),
            None => false,
        };
        walked += 1;
        std::ops::ControlFlow::<()>::Continue(())
    });
    assert!(
        same && walked == listed.len(),
        "{at}: each_child and children disagree on a node"
    );
    for c in listed {
        expr_facts(at, &c, f);
    }
    let computed = match e {
        SqlExpr::Call { r#fn, args, .. } => typing::call_type(*r#fn, args),
        SqlExpr::Case { whens, otherwise, .. } => typing::case_type(whens, otherwise.as_deref()),
        SqlExpr::Cast { value, target, .. } => typing::cast_type(value, target),
        SqlExpr::Membership { needle, collection, .. } => typing::membership_type(needle, collection),
        SqlExpr::ReduceCollection {
            reducer, collection, ..
        } => typing::reduce_collection_type(*reducer, collection),
        SqlExpr::Group { inner, .. } | SqlExpr::CompactList { list: inner, .. } => inner.r#type().clone(),
        SqlExpr::OrderedListAgg { value, .. } => typing::reducer_type(AggFn::List, value.r#type()),
        SqlExpr::ArrayLit { elements, .. } => match typing::array_lit_type(elements) {
            TypeFact::Unknown => return,
            proven => proven,
        },
        SqlExpr::StructLit { fields, .. } => typing::struct_lit_type(fields),
        SqlExpr::StructGet { source, field, .. } => match typing::struct_get_type(source, field) {
            TypeFact::Unknown => return,
            proven => proven,
        },
        SqlExpr::ScalarSubquery { subquery, .. } => typing::scalar_subquery_type(subquery),
        SqlExpr::CheckedOne {
            list, at_least_only, ..
        } => {
            if *at_least_only {
                list.r#type().clone()
            } else {
                typing::checked_one_type(list)
            }
        }
        SqlExpr::WindowCall { r#fn, .. } => typing::window_type(r#fn),
        SqlExpr::FoldCall {
            source,
            lambda,
            init,
            acc_is_list,
            ..
        } => typing::fold_type(source, lambda, init, *acc_is_list),
        SqlExpr::Reducer(r) => typing::reducer_fact(r),
        SqlExpr::StoredRead { column, .. } => column.r#type.clone(),
        // a tagged value's or list's (the dialect seam's form, 2026-11-30): main's taggedType and taggedListType
        SqlExpr::Tagged { candidates, .. } => typing::tagged_type(candidates),
        SqlExpr::TaggedList { channels, .. } => match typing::tagged_list_type(channels) {
            Ok(t) => t,
            Err(_) => return,
        },
        // a raise's text is always VARCHAR (main's RaiseText, merged 2026-11-30)
        SqlExpr::StringLit { .. }
        | SqlExpr::JsonKindLit { .. }
        | SqlExpr::TypeNameLit { .. }
        | SqlExpr::RaiseText { .. } => scalar(Scalar::Varchar),
        SqlExpr::IntLit { .. } | SqlExpr::RowOrder { .. } => scalar(Scalar::Bigint),
        // main's FloatLit constructor (register S20, merged 2026-11-30): a DOUBLE fact is the target's kind, any other
        // the DECIMAL of the digits
        SqlExpr::FloatLit { .. } if e.is_double_float_lit() => scalar(Scalar::Double),
        SqlExpr::FloatLit { value, .. } => typing::float_lit_type(value.text()),
        SqlExpr::DecimalLit { value, .. } => typing::decimal_lit_type(value),
        SqlExpr::BoolLit { .. } | SqlExpr::Exists { .. } | SqlExpr::InSubquery { .. } | SqlExpr::Quantified { .. } => {
            scalar(Scalar::Boolean)
        }
        SqlExpr::NullLit { .. } => TypeFact::Bottom,
        SqlExpr::DateLit { .. } => scalar(Scalar::Date),
        SqlExpr::TimestampLit { .. } => scalar(Scalar::Timestamp),
        SqlExpr::TimeLit { .. } => scalar(Scalar::Time),
        SqlExpr::JsonObject { .. } | SqlExpr::JsonArray { .. } | SqlExpr::JsonArrayAgg { .. } => scalar(Scalar::Json),
        SqlExpr::CheckedDefects { .. }
        | SqlExpr::CheckedChildValue { .. }
        | SqlExpr::Star { .. }
        | SqlExpr::StarExcept { .. }
        | SqlExpr::FormatLit { .. }
        | SqlExpr::DatePartLit { .. } => TypeFact::Unknown,
        // the leaves the builder supplies
        SqlExpr::Column(_) | SqlExpr::Lambda(_) | SqlExpr::PlanParam { .. } | SqlExpr::KeyCell { .. } => return,
    };
    let kind = match e {
        SqlExpr::Call { r#fn, .. } => format!("Call {fn}", fn = r#fn),
        other => lite_dialect::java::simple_name(other).to_owned(),
    };
    f.check(at, &kind, computed, e.r#type());
}

// ==================================================================
// The ops with no render oracle (rust/oracles/mir/OpsArms.java), held to main's Java
// ==================================================================

/// Every `SqlDialect` method and seam op the render oracles do not hold (2026-12-23, the SQL generation gate's item 1):
/// each line of the ops oracle (`LITE_OPS_ORACLES`: `rust/oracles/mir/ops-arms.jsonl.zst` and its siblings, which
/// `OpsArms.java` wrote from MAIN'S classes) answered by a fresh Rust dialect CALLED DIRECTLY and THROUGH THE SEAM
/// (`lite_dialect::dispatch`), each answer held to Java's: the seam's JSON value, or a refusal's Java class and
/// message. An op with no Rust twin here (`DdlSpelling`'s statics: Java-only until the overlay's shadow asks the seam)
/// or no seam op (a dialect's lexicon but DuckDb's, `inlineRows`) is counted apart, by name, never as identical. With
/// `LITE_OPS_COUNTS` (the Bazel target) the counts per op are the committed ones exactly (`tests/ops-counts.tsv`).
#[test]
#[ignore = "reads the JVM's ops oracle: LITE_OPS_ORACLES"]
fn every_op_with_no_render_oracle_answers_as_java_does() {
    if std::env::var("LITE_DIALECT_JAVA_CRASHES").is_ok() {
        return; // the crash oracle's target: the ops oracle is the differential target's
    }
    let paths = std::env::var("LITE_OPS_ORACLES").expect("LITE_OPS_ORACLES is unset: it names the ops oracle files");
    let tally = on_a_big_stack(move || {
        let mut tally = OpsTally::default();
        for path in paths.split_whitespace() {
            let file = std::fs::File::open(path).unwrap_or_else(|e| panic!("cannot open {path}: {e}"));
            let name = path.rsplit('/').next().unwrap_or(path).to_owned();
            for (i, line) in BufReader::new(file).lines().enumerate() {
                let line = line.unwrap_or_else(|e| panic!("{path}:{}: {e}", i + 1));
                ops_line(&format!("{name}:{}", i + 1), &line, &mut tally);
            }
        }
        tally
    });
    let table = tally.rows();
    log(&format!(
        "[ops-differential] op\tlines\tdirect identical\tseam identical\tno Rust twin\tno seam op\tJava's refusals\n{}",
        table
            .lines()
            .map(|l| format!("[ops-differential] {l}\n"))
            .collect::<String>()
    ));
    for d in tally.different.iter().take(SHOWN) {
        eprintln!("{d}");
    }
    if let Ok(dir) = std::env::var("LITE_DIALECT_COUNTS_OUT") {
        std::fs::write(format!("{dir}/ops-counts.tsv"), &table).unwrap();
        std::fs::write(format!("{dir}/ops-different.txt"), tally.different.join("\n")).unwrap();
    }
    assert!(!tally.ops.is_empty(), "the ops oracle holds no line");
    assert!(
        tally.different.is_empty(),
        "{} answers of the ops with no render oracle differ from Java's",
        tally.different.len()
    );
    if let Some(committed) = pinned("LITE_OPS_COUNTS") {
        let committed: Vec<&str> = committed
            .lines()
            .filter(|l| !l.starts_with('#') && !l.is_empty() && !inline_row(l))
            .collect();
        assert_eq!(
            committed,
            table.lines().collect::<Vec<_>>(),
            "the ops counts are not the committed ones (tests/ops-counts.tsv)"
        );
    }
}

#[derive(Default)]
struct OpsTally {
    /// per op: lines, direct identical, seam identical, no Rust twin, no seam op, Java's refusals
    ops: BTreeMap<String, [usize; 6]>,
    different: Vec<String>,
}

impl OpsTally {
    fn rows(&self) -> String {
        let mut out = String::new();
        let mut sum = [0usize; 6];
        for (op, n) in &self.ops {
            let _ = writeln!(out, "{op}\t{}\t{}\t{}\t{}\t{}\t{}", n[0], n[1], n[2], n[3], n[4], n[5]);
            for (s, v) in sum.iter_mut().zip(n) {
                *s += v;
            }
        }
        let _ = writeln!(
            out,
            "TOTAL\t{}\t{}\t{}\t{}\t{}\t{}",
            sum[0], sum[1], sum[2], sum[3], sum[4], sum[5]
        );
        out
    }
}

/// Java's answer of an ops line: the seam's JSON value, or the exception's class and message.
fn ops_java(a: &Obj) -> Result<Node, (String, String)> {
    match a.get("ok") {
        Some(v) => Ok(v.clone()),
        None => Err((
            a.str("throws").unwrap().to_owned(),
            a.str("message").unwrap().to_owned(),
        )),
    }
}

fn ops_same(java: &Result<Node, (String, String)>, rust: &Result<Node, Refusal>) -> bool {
    match (java, rust) {
        (Ok(j), Ok(r)) => j == r,
        (Err((class, message)), Err(r)) => class == r.class && *message == r.message,
        _ => false,
    }
}

fn ops_line(at: &str, line: &str, tally: &mut OpsTally) {
    let doc = parse_with_depth(line, MAX_DEPTH).unwrap_or_else(|e| panic!("{at}: {e}"));
    let doc = doc.as_obj().unwrap();
    let dialect = doc.str("dialect").unwrap();
    let op = doc.str("op").unwrap();
    let config = doc.obj_or_null("config").unwrap();
    let mir = doc.get("mir").unwrap();
    // a SET of main's (`Set<SqlFn>`: an EnumSet, read in the enum's order) is held as a set: both sides sorted
    let as_set = |v: Node| match v {
        Node::Arr(mut items) if op == "operandsInAQuery" => {
            items.sort_by_key(to_compact);
            Node::Arr(items)
        }
        other => other,
    };
    let java = ops_java(doc.obj("answer").unwrap()).map(as_set);
    let spec = spec(dialect, config);
    let n = tally.ops.entry(op.to_owned()).or_default();
    n[0] += 1;
    if java.is_err() {
        n[5] += 1;
    }
    let shown = |r: &Result<Node, Refusal>| match r {
        Ok(v) => to_compact(v),
        Err(r) => format!("{r}"),
    };
    // called directly
    let direct = match open(&spec) {
        Err(refusal) => Some(Err(refusal)),
        Ok(d) => ops_direct(d.as_ref(), dialect, config, op, mir),
    };
    match &direct {
        None => n[3] += 1,
        Some(r) if ops_same(&java, r) => n[1] += 1,
        Some(r) => tally.different.push(format!(
            "{at} {dialect} {op} DIRECT {}\n    java   {}\n    rust   {}",
            to_compact(mir),
            raw_answer(line),
            shown(r)
        )),
    }
    // through the seam
    let seam = ops_seam(dialect, op, mir).and_then(|(seam_op, args, pick)| {
        let answer = dispatch(&spec, seam_op, &args);
        // an op this tree's seam does not have (the shadows' ops, before their merge): counted, never identical
        if matches!(&answer, Err(r) if r.message == format!("unknown dialect op '{seam_op}'")) {
            return None;
        }
        Some(answer.map(|json| {
            let v = parse_with_depth(&json, MAX_DEPTH + 1).unwrap_or_else(|e| panic!("{at}: the seam's JSON: {e}"));
            match pick {
                None => as_set(v),
                Some(key) => v
                    .as_obj()
                    .unwrap()
                    .get(key)
                    .unwrap_or_else(|| panic!("{at}: the seam's {seam_op} has no {key}"))
                    .clone(),
            }
        }))
    });
    match &seam {
        None => n[4] += 1,
        Some(r) if ops_same(&java, r) => n[2] += 1,
        Some(r) => tally.different.push(format!(
            "{at} {dialect} {op} SEAM {}\n    java   {}\n    rust   {}",
            to_compact(mir),
            raw_answer(line),
            shown(r)
        )),
    }
}

/// The seam's op, its args and the key of its answer that holds this op's (a fact of `facts`, a table of
/// `duckdb.tables`); `None` where the seam has no op for it.
fn ops_seam(dialect: &str, op: &str, mir: &Node) -> Option<(&'static str, String, Option<&'static str>)> {
    let m = to_compact(mir);
    let under = |key: &str| format!("{{\"{key}\":{m}}}");
    Some(match op {
        "seamFacts" => ("facts", "{}".to_owned(), None),
        "finestTimestampDigits" => ("facts", "{}".to_owned(), Some("finestTimestampDigits")),
        "physicalName" => ("physicalName", under("name"), None),
        "storedName" => ("storedName", m, None),
        "insertColumnName" => ("insertColumnName", m, None),
        "tableName" => ("tableName", m, None),
        "wireTypeName" => ("wireTypeName", under("driverTypeName"), None),
        "typingWireName" => ("typingWireName", under("driverTypeName"), None),
        "deliversOwn" => ("deliversOwn", m, None),
        "script" => ("script", under("statements"), None),
        "catalogType" => ("catalogType", under("column"), None),
        "catalogColumnsQuery" => ("catalogColumnsQuery", m, None),
        "bareNameReaches" => ("bareNameReaches", under("catalogName"), None),
        "copySelectList" => ("copySelectList", under("conversions"), None),
        "readsStored" => ("readsStored", under("type"), None),
        "host.openDatabase" => ("host.openDatabase", under("name"), None),
        "host.useDatabase" => ("host.useDatabase", under("name"), None),
        "host.closeDatabase" => ("host.closeDatabase", under("name"), None),
        "host.statements" => ("host.statements", under("operation"), None),
        "host.transaction" => ("host.transaction", "{}".to_owned(), None),
        "query.renderInline" => ("query.renderInline", under("query"), None),
        "duckdb.tables" => ("duckdb.tables", "{}".to_owned(), None),
        "lexicon" if dialect == "DuckDb" => ("duckdb.tables", "{}".to_owned(), Some("lexicon")),
        "catalogTypes" if dialect == "DuckDb" => ("duckdb.tables", "{}".to_owned(), Some("catalogTypes")),
        "catalogRefused" if dialect == "DuckDb" => ("duckdb.tables", "{}".to_owned(), Some("catalogRefused")),
        "lexicon" | "catalogTypes" | "catalogRefused" => return None,
        // the ops the overlay's shadows ask (stage S's `shadows`): held through the seam where this tree's seam has
        // them, counted `no seam op` where it answers `unknown dialect op` ([`ops_line`])
        "inlineRows" => ("inlineRows", under("payload"), None),
        "quotedIdentifier" => ("quotedIdentifier", m, None),
        "operandsInAQuery" => ("operandsInAQuery", "{}".to_owned(), None),
        "ddlSpelling.engineText" | "ddlSpelling.sized" | "ddlSpelling.scaled" => {
            ("ddlSpelling.engineText", under("type"), None)
        }
        "ddlSpelling.unspelled" => ("ddlSpelling.unspelled", m, None),
        "h2.settings" => ("h2.settings", m, None),
        "h2.freedByTheEngine" => ("h2.freedByTheEngine", "{}".to_owned(), None),
        "duckdb.joinCondition" => ("duckdb.joinCondition", m, None),
        // CatalogModel's statics, which the overlay's shadow of the class asks (stage S step S4)
        "catalogModel.database" => ("catalogModel.database", m, None),
        "catalogModel.several" => ("catalogModel.several", m, None),
        "catalogModel.copyConversions" => ("catalogModel.copyConversions", m, None),
        "catalogModel.ident" => ("catalogModel.ident", under("name"), None),
        "catalogModel.sqlIdent" => ("catalogModel.sqlIdent", under("name"), None),
        other => panic!("the ops oracle's op {other} is not known to the differential"),
    })
}

/// One op answered by a dialect called directly, as the seam's JSON value; `None` where Rust has no twin of it.
fn ops_direct(
    d: &dyn SqlDialect,
    dialect: &str,
    config: Option<&Obj>,
    op: &str,
    mir: &Node,
) -> Option<Result<Node, Refusal>> {
    use lite_dialect::seam::{catalog_type_json, read_catalog_column, read_conversion};
    let bad = |e: lite_json::Error| Refusal::illegal_argument(e.0);
    let texts = |v: Vec<String>| Node::Arr(v.into_iter().map(Node::Str).collect());
    let o = || mir.as_obj().unwrap();
    let s = || mir.as_str().unwrap();
    let or_null = || match mir {
        Node::Str(s) => Some(s.as_str()),
        _ => None,
    };
    let types = |table: Vec<(&'static str, lite_dialect::catalog_model::CatalogType)>| {
        let mut out = Obj::new();
        for (name, t) in &table {
            out.insert(*name, catalog_type_json(t));
        }
        Node::Obj(out)
    };
    let refused = || {
        let mut out = Obj::new();
        for (name, why) in lite_dialect::duckdb::CATALOG_REFUSED {
            out.insert(*name, Node::Str((*why).to_owned()));
        }
        Node::Obj(out)
    };
    // no twin this tree exports: DdlSpelling's (the shadows' `ddl_spelling`), the operand lists and H2.settings (private
    // to the crate: the seam's ops are their door)
    if op.starts_with("ddlSpelling.") || op == "operandsInAQuery" || op == "h2.settings" {
        return None;
    }
    Some((|| -> Result<Node, Refusal> {
        Ok(match op {
            "seamFacts" => ops_facts(d),
            "finestTimestampDigits" => num(i64::from(d.finest_timestamp_digits())),
            "physicalName" => Node::Str(d.physical_name(s())),
            "storedName" => Node::Str(d.stored_name(o().str("name").unwrap(), o().bool("declaredQuoted").unwrap())),
            "insertColumnName" => {
                Node::Str(d.insert_column_name(o().str("name").unwrap(), o().bool("declaredQuoted").unwrap()))
            }
            "tableName" => {
                let q = o().obj("quoting").unwrap();
                let quoting = lite_sql::NameQuoting {
                    schema: q.bool("schema").unwrap(),
                    table: q.bool("table").unwrap(),
                };
                Node::Str(d.table_name_spelled(o().str("name").unwrap(), quoting))
            }
            "wireTypeName" => Node::Str(d.wire_type_name(or_null())),
            "typingWireName" => d.typing_wire_name(or_null()).map_or(Node::Null, Node::Str),
            "deliversOwn" => {
                let label = lite_sql::read_type(o().obj("label").unwrap()).map_err(bad)?;
                Node::Bool(d.delivers_own(&label, o().str("wire").unwrap()))
            }
            "script" => {
                let statements: Vec<String> = mir
                    .as_arr()
                    .unwrap()
                    .iter()
                    .map(|n| n.as_str().unwrap().to_owned())
                    .collect();
                Node::Str(d.script(&statements))
            }
            "catalogType" => catalog_type_json(&d.catalog_type(&read_catalog_column(o())?)?),
            "catalogColumnsQuery" => {
                Node::Str(d.catalog_columns_query(o().str("schema").unwrap(), o().str("table").unwrap())?)
            }
            "bareNameReaches" => Node::Bool(d.bare_name_reaches(s())?),
            "copySelectList" => {
                let conversions = mir
                    .as_arr()
                    .unwrap()
                    .iter()
                    .map(|n| read_conversion(n.as_obj().unwrap()))
                    .collect::<Result<Vec<_>, Refusal>>()?;
                Node::Str(d.copy_select_list(&conversions)?)
            }
            "catalogModel.database" => {
                let columns = lite_dialect::seam::read_catalog_columns(o(), "columns")?;
                lite_dialect::seam::catalog_database_json(
                    &lite_dialect::catalog_model::database(
                        o().str("path").unwrap(),
                        o().str_or_null("schema").unwrap(),
                        o().str("table").unwrap(),
                        &columns,
                        d,
                        o().bool("convertible").unwrap(),
                    )?,
                    true,
                )
            }
            "catalogModel.several" => {
                let tables = o()
                    .arr("tables")
                    .unwrap()
                    .iter()
                    .map(|n| {
                        let t = n.as_obj().unwrap();
                        Ok(lite_dialect::catalog_model::CatalogTable {
                            schema: t.str_or_null("schema").unwrap().map(str::to_owned),
                            name: t.str("table").unwrap().to_owned(),
                            columns: lite_dialect::seam::read_catalog_columns(t, "columns")?,
                            convertible: t.bool("convertible").unwrap(),
                        })
                    })
                    .collect::<Result<Vec<_>, Refusal>>()?;
                let (whole, each) =
                    lite_dialect::catalog_model::database_several(o().str("path").unwrap(), &tables, d)?;
                let mut out = Obj::new();
                out.insert("text", Node::Str(whole));
                out.insert(
                    "tables",
                    Node::Arr(
                        each.iter()
                            .map(|t| lite_dialect::seam::catalog_database_json(t, false))
                            .collect(),
                    ),
                );
                Node::Obj(out)
            }
            "catalogModel.copyConversions" => lite_dialect::seam::conversions_json(
                &lite_dialect::catalog_model::copy_conversions(
                    &lite_dialect::seam::read_catalog_columns(o(), "columns")?,
                    d,
                )?,
            ),
            "catalogModel.ident" => Node::Str(lite_dialect::catalog_model::ident(s(), d)?),
            "catalogModel.sqlIdent" => Node::Str(lite_dialect::catalog_model::sql_ident(s())),
            "readsStored" => Node::Bool(d.reads_stored(&lite_sql::read_column_type(o()).map_err(bad)?)),
            "host.openDatabase" => texts(d.host_operations().open_database(s())?),
            "host.useDatabase" => texts(d.host_operations().use_database(s())?),
            "host.closeDatabase" => texts(d.host_operations().close_database(s())?),
            "host.statements" => texts(
                d.host_operations()
                    .statements(&lite_dialect::host_ops::read_operation(mir)?)?,
            ),
            "host.transaction" => d.host_operations().transaction()?.map_or(Node::Null, |t| {
                let mut out = Obj::new();
                out.insert("begin", texts(t.begin));
                out.insert("commit", texts(t.commit));
                out.insert("rollback", texts(t.rollback));
                Node::Obj(out)
            }),
            "query.renderInline" => Node::Str(d.render_inline(read_query(o()).map_err(bad)?)?),
            "lexicon" => ops_lexicon(dialect, config)?,
            "catalogTypes" if dialect == "DuckDb" => types(lite_dialect::duckdb::catalog_types()),
            "catalogTypes" if dialect == "Postgres" => types(lite_dialect::postgres::catalog_types()),
            "catalogRefused" if dialect == "DuckDb" => refused(),
            "duckdb.tables" => {
                let mut out = Obj::new();
                out.insert("lexicon", ops_lexicon(dialect, config)?);
                out.insert("catalogTypes", types(lite_dialect::duckdb::catalog_types()));
                out.insert("catalogRefused", refused());
                Node::Obj(out)
            }
            "inlineRows" => {
                let p = o();
                let SqlSource::SourceUrl(source) = read_source(p.obj("source").unwrap()).map_err(bad)? else {
                    panic!("an inlineRows input's source is a sourceUrl");
                };
                let elements = p
                    .arr("elements")
                    .unwrap()
                    .iter()
                    .map(|n| n.as_str().unwrap().to_owned())
                    .collect();
                let payload = DataPayload::new(
                    source,
                    elements,
                    p.i64("boundBefore").unwrap(),
                    p.bool("runValues").unwrap(),
                )?;
                write_source(&lite_dialect::dialect::inline_rows(&payload)?)
            }
            "quotedIdentifier" => {
                let quote = o().str("quote").unwrap().chars().next().unwrap();
                Node::Bool(lite_dialect::ansi::quoted_identifier(o().str("name").unwrap(), quote))
            }
            "h2.freedByTheEngine" => texts(lite_dialect::h2::FREED_BY_THE_ENGINE.clone()),
            "duckdb.joinCondition" => {
                use lite_dialect::AnsiSqlRenderer;
                let kind = JoinKind::from_name(o().str("kind").unwrap()).expect("a join kind");
                let on = lite_sql::read_expr(o().obj("on").unwrap()).map_err(bad)?;
                let mut out = Obj::new();
                match lite_dialect::DuckDb::new().join_condition(kind, &on) {
                    std::borrow::Cow::Borrowed(_) => out.insert("kept", Node::Bool(true)),
                    std::borrow::Cow::Owned(e) => {
                        out.insert("kept", Node::Bool(false));
                        out.insert("on", lite_sql::write_expr(&e));
                    }
                }
                Node::Obj(out)
            }
            _ => unreachable!("{op}"),
        })
    })())
}

fn num(n: i64) -> Node {
    Node::Num(lite_json::Num::from_i64(n))
}

/// The facts object built from the trait's methods (main's 20 `SqlDialect` fact methods, in the seam's key order).
fn ops_facts(d: &dyn SqlDialect) -> Node {
    use lite_dialect::seam::refused_json;
    let texts = |v: Vec<String>| Node::Arr(v.into_iter().map(Node::Str).collect());
    let pairs = |fields: Vec<(&str, Node)>| {
        let mut o = Obj::new();
        for (k, v) in fields {
            o.insert(k, v);
        }
        Node::Obj(o)
    };
    pairs(vec![
        ("relational", Node::Bool(d.relational())),
        ("inProcess", Node::Bool(d.in_process())),
        (
            "dropsStagedTablesWithTheirTransaction",
            Node::Bool(d.drops_staged_tables_with_their_transaction()),
        ),
        ("needsStaticPivot", Node::Bool(d.needs_static_pivot())),
        ("inMemoryPath", d.in_memory_path().map_or(Node::Null, Node::Str)),
        ("scriptAbort", d.script_abort().map_or(Node::Null, Node::Str)),
        ("sessionSetup", texts(d.session_setup())),
        (
            "keysSnapshot",
            match d.keys_snapshot() {
                Ok(k) => Node::Str(k.as_str().to_owned()),
                Err(r) => refused_json(&r),
            },
        ),
        (
            "resultColumnLimit",
            match d.result_column_limit() {
                Ok(limit) => limit.map_or(Node::Null, |n| num(i64::from(n))),
                Err(r) => refused_json(&r),
            },
        ),
        (
            "verdictSavepoint",
            d.verdict_savepoint().map_or(Node::Null, |s| {
                pairs(vec![
                    ("set", Node::Str(s.set)),
                    ("rollbackTo", Node::Str(s.rollback_to)),
                    ("release", Node::Str(s.release)),
                ])
            }),
        ),
        ("fusedStatementBudget", num(i64::from(d.fused_statement_budget()))),
        ("timestampColumnDigits", num(i64::from(d.timestamp_column_digits()))),
        ("finestTimestampDigits", num(i64::from(d.finest_timestamp_digits()))),
        (
            "raiseReadBack",
            d.raise_read_back().map_or(Node::Null, |r| {
                pairs(vec![("read", Node::Str(r.read)), ("reset", Node::Str(r.reset))])
            }),
        ),
        (
            "databaseSettings",
            d.database_settings().map_or(Node::Null, |s| {
                pairs(vec![
                    (
                        "required",
                        Node::Arr(
                            s.required
                                .into_iter()
                                .map(|(name, value)| {
                                    pairs(vec![("name", Node::Str(name)), ("value", Node::Str(value))])
                                })
                                .collect(),
                        ),
                    ),
                    ("readBack", Node::Str(s.read_back)),
                ])
            }),
        ),
        (
            "writesEachReadOfAWithAgain",
            Node::Bool(d.writes_each_read_of_a_with_again()),
        ),
        ("stagesSharedRelations", Node::Bool(d.stages_shared_relations())),
        ("testSessionSetup", texts(d.test_session_setup())),
        ("floatLiteralKind", Node::Str(d.float_literal_kind().to_owned())),
        ("fusedMembers", num(i64::from(d.fused_members()))),
    ])
}

/// The lexicon a dialect's renderer was made with (`AnsiSqlRenderer::lexicon`, of the concrete type): its quote
/// character and its reserved words, sorted.
fn ops_lexicon(dialect: &str, config: Option<&Obj>) -> Result<Node, Refusal> {
    use lite_dialect::{
        AnsiSqlRenderer, BigQuery, ClickHouse, Databricks, DuckDb, H2, Lexicon, MariaDb, MongoDb, Postgres, Snowflake,
        Sqlite, Trino,
    };
    fn json(l: &Lexicon) -> Node {
        let mut words: Vec<&str> = l.reserved_words().collect();
        words.sort_unstable();
        let mut o = Obj::new();
        o.insert("quoteChar", Node::Str(l.quote_char().to_string()));
        o.insert(
            "reservedWords",
            Node::Arr(words.into_iter().map(|w| Node::Str(w.to_owned())).collect()),
        );
        Node::Obj(o)
    }
    Ok(match dialect {
        "DuckDb" => json(DuckDb::new().lexicon()),
        "H2" => match config {
            None => json(H2::new().lexicon()),
            Some(c) => {
                let settings = c
                    .arr("settings")
                    .unwrap()
                    .iter()
                    .map(|pair| {
                        let pair = pair.as_arr().unwrap();
                        (
                            pair[0].as_str().unwrap().to_owned(),
                            pair[1].as_str().unwrap().to_owned(),
                        )
                    })
                    .collect();
                json(H2::with_settings(settings)?.lexicon())
            }
        },
        "Postgres" => json(Postgres::new().lexicon()),
        "SQLite" => json(Sqlite::new().lexicon()),
        "Trino" => json(Trino::new().lexicon()),
        "Databricks" => json(Databricks::new().lexicon()),
        "ClickHouse" => json(ClickHouse::new().lexicon()),
        "BigQuery" => json(BigQuery::new().lexicon()),
        "Snowflake" => json(Snowflake::new().lexicon()),
        "MariaDb" => json(MariaDb::new().lexicon()),
        "MySql" => json(MariaDb::mysql().lexicon()),
        "MongoDb" => json(MongoDb::new().lexicon()),
        other => panic!("no dialect {other}"),
    })
}

/// A row of `tests/ops-counts.tsv` that is the inline differential's: `query.renderInline`, then a DIALECT (the ops
/// differential's own row of that op -- the suite's four side calls -- has a count there).
fn inline_row(l: &str) -> bool {
    let mut f = l.split('\t');
    f.next() == Some("query.renderInline") && f.next().is_some_and(|d| DIALECTS.contains(&d))
}

/// The product's dialects (the oracles' `dialect` field; any other is a constructed line's).
const DIALECTS: [&str; 12] = [
    "DuckDb",
    "H2",
    "Postgres",
    "SQLite",
    "Trino",
    "Databricks",
    "ClickHouse",
    "BigQuery",
    "Snowflake",
    "MariaDb",
    "MySql",
    "MongoDb",
];

/// The classes of a JDK crash (the stage B lead's rule, 2026-11-30: a raw `java.lang` exception out of the renderer,
/// never a refusal main wrote).
const JDK_CRASHES: [&str; 6] = [
    "java.lang.IndexOutOfBoundsException",
    "java.lang.ArrayIndexOutOfBoundsException",
    "java.lang.StringIndexOutOfBoundsException",
    "java.lang.ClassCastException",
    "java.lang.NullPointerException",
    "java.util.NoSuchElementException",
];

/// `renderAlone` (main's `SqlDialect.renderAlone(SqlQuery)` at `e1ec68ff6f`; stage R, T4) over EVERY frozen query
/// input the library reads: the frozen files hold no answer of it (the stores are the pin's, before the op), so what is
/// held is what holds of any input -- every dialect's but Snowflake's answers its `renderStatement` (a statement or a
/// refusal, the same one); Snowflake's answers its `renderStatement` where something keeps the statement, and where
/// nothing does a statement with `TIMEZONE = UTC` beside it, no bind and no region (a statement that goes alone holds
/// every value it reads), written from the same tree (a refusal of `renderStatement` is a refusal here). Printed: how
/// many of Snowflake's inputs go alone. An input the library's reader refuses (the pin's shape of a key main moved)
/// is counted apart: no render is asked of it.
///
/// ONE MORE ANSWER IS MAIN'S OWN, counted apart and printed: a statement nothing keeps that is WRITTEN PER KEY (an
/// output of origin `PER_KEY`, a dynamic pivot's generated columns: `SnowflakeLoneStatements.keptBy` names no such
/// thing) is refused by `RenderedStatement`'s constructor as main's Java refuses it -- `IllegalArgumentException`: `a
/// statement that goes alone holds every value it reads, and this one is handed 0 and written per key <n> times`.
/// Followed as main is (read in main's source at `e1ec68ff6f`, `Snowflake.renderAlone` and the record's constructor;
/// no Java answer of these inputs is frozen).
#[test]
#[ignore = "reads the JVM's oracles: LITE_ORACLES"]
fn render_alone_is_the_statement_of_a_run_or_goes_alone_over_every_frozen_query() {
    if std::env::var("LITE_DIALECT_JAVA_CRASHES").is_ok() {
        return; // the crash oracle's target
    }
    let (asked, alone, per_key, unread, different) = on_a_big_stack(move || {
        let (mut asked, mut alone, mut unread) = (BTreeMap::<String, usize>::new(), 0usize, 0usize);
        let mut per_key = Vec::new();
        let mut different = Vec::new();
        let mut seen: HashSet<(String, u64)> = HashSet::new();
        let keep = |l: &str| l.contains(",\"op\":\"query.render\",") || l.contains(",\"op\":\"query.renderStatement\",");
        each_line(&keep, &mut |at, line| {
            let dialect = line["{\"dialect\":\"".len()..].split('"').next().unwrap().to_owned();
            if !DIALECTS.contains(&dialect.as_str()) {
                return; // a constructed line: no dialect's answer
            }
            let raw = raw_mir(&line);
            if !seen.insert((dialect.clone(), fnv(raw))) {
                return;
            }
            let mir = parse_with_depth(raw, MAX_DEPTH).unwrap();
            let read = || read_query(mir.as_obj().unwrap());
            if read().is_err() {
                unread += 1;
                return;
            }
            *asked.entry(dialect.clone()).or_default() += 1;
            let d = || fresh(&dialect, None).unwrap();
            let statement = d().render_statement(read().unwrap());
            let lone = d().render_alone(read().unwrap());
            let same = match (&statement, &lone) {
                (Ok(a), Ok(b)) => a == b,
                (Err(a), Err(b)) => a.class == b.class && a.message == b.message,
                _ => false,
            };
            let went = match &lone {
                Ok(l) if dialect == "Snowflake" && l.alone.is_some() => {
                    alone += 1;
                    statement.is_ok()
                        && l.alone == Some(vec![("TIMEZONE".to_owned(), "UTC".to_owned())])
                        && l.binds.is_empty()
                        && l.regions.is_empty()
                }
                _ => false,
            };
            // main's own refusal of a statement nothing keeps that is written per key
            let refused_per_key = match (&statement, &lone) {
                (Ok(st), Err(r)) if dialect == "Snowflake" && st.binds.is_empty() && !st.regions.is_empty() => {
                    r.class == "java.lang.IllegalArgumentException"
                        && r.message
                            == format!(
                                "a statement that goes alone holds every value it reads, and this one is handed 0 and \
                                 written per key {} times",
                                st.regions.len()
                            )
                }
                _ => false,
            };
            if refused_per_key {
                per_key.push(at.clone());
            }
            if !same && !went && !refused_per_key {
                let text = |r: &Result<RenderedStatement, Refusal>| match r {
                    Ok(s) => format!("{:?} {}", s.alone, &s.sql[..s.sql.len().min(200)]),
                    Err(r) => format!("{r}"),
                };
                different.push(format!("{at} {dialect}: statement {}; alone {}", text(&statement), text(&lone)));
            }
        });
        (asked, alone, per_key, unread, different)
    });
    println!(
        "renderAlone over the frozen queries: asked {asked:?}; {alone} of Snowflake's go alone; {} of Snowflake's are \
         written per key with nothing keeping them, refused as main's constructor refuses them ({per_key:?}); {unread} \
         inputs the reader refuses (the pin's shape), not asked",
        per_key.len()
    );
    assert!(
        different.is_empty(),
        "{} inputs whose renderAlone is neither the statement of a run nor one that goes alone; the first 20:\n{}",
        different.len(),
        different[..different.len().min(20)].join("\n")
    );
    assert!(asked.get("Snowflake").is_some_and(|n| *n > 0), "no input of Snowflake's was asked");
    assert!(alone > 0, "none of Snowflake's frozen inputs goes alone");
}

/// `renderInline` (main's `SqlDialect.renderInline(SqlQuery)`) over EVERY frozen `query.render` input: the frozen
/// files hold no answer of it, so `OpsArms.java derive` answered each distinct input with main's classes and froze the
/// answers as hashes (`LITE_OPS_INLINE`: `rust/oracles/mir/inline-answers.tsv.zst`, a row `dialect, config,
/// fnv(MirJson text), text|throws, fnv(answer), class`). Each dialect called directly answers every one identically
/// (the SQL text; a refusal's class and message); the seam's `query.renderInline` is held to the direct call over the
/// same inputs by the seam tests. A JDK crash of Java's (a `java.lang` class) is held as the crash oracle's are: a
/// refusal of the same class, counted apart. An input in the seam's tagged form (a `tagged` value or list) has no
/// Java answer -- main's own MirJson reads none -- and is counted apart; any other input with no row fails. With
/// `LITE_OPS_COUNTS` the counts are the committed ones exactly.
#[test]
#[ignore = "reads the JVM's oracles and the inline answers: LITE_ORACLES, LITE_OPS_INLINE"]
fn render_inline_answers_as_java_does_over_every_frozen_query() {
    if std::env::var("LITE_DIALECT_JAVA_CRASHES").is_ok() {
        return; // the crash oracle's target
    }
    let path = std::env::var("LITE_OPS_INLINE").expect("LITE_OPS_INLINE is unset: it names inline-answers.tsv");
    let (rows, different) = on_a_big_stack(move || {
        let mut java: HashMap<(String, String, u64), (bool, u64, String)> = HashMap::new();
        let text = std::fs::read_to_string(&path).unwrap_or_else(|e| panic!("{path}: {e}"));
        for row in text.lines().filter(|l| !l.starts_with('#')) {
            let f: Vec<&str> = row.split('\t').collect();
            assert_eq!(f.len(), 6, "{path}: a row of six fields: {row}");
            let hex = |h: &str| u64::from_str_radix(h, 16).unwrap_or_else(|e| panic!("{path}: {h}: {e}"));
            let before = java.insert(
                (f[0].to_owned(), f[1].to_owned(), hex(f[2])),
                (f[3] == "text", hex(f[4]), f[5].to_owned()),
            );
            assert!(before.is_none(), "{path}: an input twice: {row}");
        }
        // per dialect: inputs, identical, Java's JDK crashes answered by a refusal of the class, not in Java's file
        let mut counts: BTreeMap<String, [usize; 4]> = BTreeMap::new();
        let mut different = Vec::new();
        let mut seen: HashSet<(String, String, u64)> = HashSet::new();
        each_line(&|l: &str| l.contains(",\"op\":\"query.render\","), &mut |at, line| {
            let dialect = line["{\"dialect\":\"".len()..].split('"').next().unwrap().to_owned();
            // the first dump's lines name no configuration: null
            let config = match line
                .find(",\"config\":")
                .filter(|at| *at < line.find(",\"mir\":").unwrap())
            {
                Some(at) => line[at + 10..at + 10 + line[at + 10..].find(",\"fresh\":").unwrap()].to_owned(),
                None => "null".to_owned(),
            };
            if !DIALECTS.contains(&dialect.as_str()) {
                return; // a constructed line: no dialect's answer
            }
            let raw = raw_mir(&line);
            let key = (dialect.clone(), config.clone(), fnv(raw));
            if !seen.insert(key.clone()) {
                return;
            }
            let n = counts.entry(dialect.clone()).or_default();
            n[0] += 1;
            let Some((is_text, hash, class)) = java.get(&key) else {
                // the seam's tagged form (a tagged value or list): main's own MirJson reads none, so main's Java
                // answered no row; any other missing row is a hole
                if raw.contains("\"_type\":\"tagged\"") || raw.contains("\"_type\":\"taggedList\"") {
                    n[3] += 1;
                } else {
                    different.push(format!("{at} {dialect}: the inline answers hold no row of this input"));
                }
                return;
            };
            let config = parse_with_depth(&config, MAX_DEPTH).unwrap();
            let mir = parse_with_depth(raw, MAX_DEPTH).unwrap();
            let rust = fresh(&dialect, config.as_obj().ok())
                .and_then(|d| d.render_inline(read_query(mir.as_obj().unwrap()).unwrap()));
            let (rust_hash, rust_class) = match &rust {
                Ok(sql) => (fnv(&format!("text\0{sql}")), "-"),
                Err(r) => (fnv(&format!("throws\0{}\0{}", r.class, r.message)), r.class),
            };
            if rust.is_ok() == *is_text && rust_hash == *hash {
                n[1] += 1;
            } else if !is_text && JDK_CRASHES.contains(&class.as_str()) && rust_class == class {
                n[2] += 1;
            } else {
                different.push(format!(
                    "{at} {dialect}: java {} {hash:016x} {class}, rust {}",
                    if *is_text { "text" } else { "throws" },
                    match &rust {
                        Ok(sql) => format!("text {}", &sql[..sql.len().min(300)]),
                        Err(r) => format!("{r}"),
                    }
                ));
            }
        });
        let mut rows = String::new();
        for (dialect, n) in &counts {
            let _ = writeln!(
                rows,
                "query.renderInline\t{dialect}\t{}\t{}\t{}\t{}",
                n[0], n[1], n[2], n[3]
            );
        }
        (rows, different)
    });
    log(&format!(
        "[inline-differential] op\tdialect\tinputs\tidentical\tJava's JDK crash, the class's refusal\ttagged form, no Java answer\n{}",
        rows.lines()
            .map(|l| format!("[inline-differential] {l}\n"))
            .collect::<String>()
    ));
    for d in different.iter().take(SHOWN) {
        eprintln!("{d}");
    }
    if let Ok(dir) = std::env::var("LITE_DIALECT_COUNTS_OUT") {
        std::fs::write(format!("{dir}/inline-counts.tsv"), &rows).unwrap();
        std::fs::write(format!("{dir}/inline-different.txt"), different.join("\n")).unwrap();
    }
    assert!(!rows.is_empty(), "the oracles hold no query.render line");
    assert!(
        different.is_empty(),
        "{} inline renders differ from Java's",
        different.len()
    );
    if let Some(committed) = pinned("LITE_OPS_COUNTS") {
        let committed: Vec<&str> = committed.lines().filter(|l| inline_row(l)).collect();
        assert_eq!(
            committed,
            rows.lines().collect::<Vec<_>>(),
            "the inline counts are not the committed ones (tests/ops-counts.tsv)"
        );
    }
}

/// THE HAND-OFF'S DEPTH LIMIT (`rust/oracles/mir/listed-differences.tsv`, the depth row): until stage S step S3 the
/// seam read a MIR nested at most 4,096 levels and refused a deeper one, where main's Java -- which holds the tree,
/// never its JSON -- renders it while its thread's stack lasts (`OpsArms.java depth`, measured: a projection of 4,091
/// nested groups, 4,097 levels, answered by all twelve dialects on a 2 MB thread; `DepthMain.java`: 24,640 groups at
/// Trino). The seam now reads `lite_sql::MAX_DEPTH` levels (65,536) outside a type's own nesting, above the deepest
/// tree main was measured to answer on any shape (52,807 levels), and refuses a deeper one with main's class: the
/// answers of 4,090 and 4,091 groups are main's (8,205 and 8,207 chars), 65,530 groups answer, 65,531 are refused.
#[test]
fn a_query_nested_past_the_hand_offs_depth_limit_is_refused_by_the_seam() {
    let typed = r#"{"_type":"typed","sqlType":{"_type":"scalar","name":"BIGINT"},"nullable":false}"#;
    let query = move |groups: usize| {
        let mut e = format!(r#"{{"_type":"intLit","type":{typed},"value":1}}"#);
        for _ in 0..groups {
            e = format!(r#"{{"_type":"group","type":{typed},"inner":{e}}}"#);
        }
        format!(
            r#"{{"query":{{"_type":"select","projections":[{{"expr":{e},"alias":"x","out":null}}],"distinct":false,"from":{{"_type":"table","name":"t","alias":"t","outputs":[{{"name":"x","type":{{"_type":"scalar","name":"DOUBLE"}},"nullable":true,"origin":"DERIVED"}}],"call":false,"storedTypes":{{}},"quoting":{{"schema":false,"table":false}}}},"where":null,"groupBy":[],"orderBy":[],"limit":null,"outputs":[]}}}}"#
        )
    };
    on_a_big_stack(move || {
        let spec = spec("DuckDb", None);
        let chars = |groups: usize| {
            let at = dispatch(&spec, "query.render", &query(groups))
                .unwrap_or_else(|r| panic!("{groups} groups are read: {r}"));
            // (the answer is one JSON string)
            parse_with_depth(&at, 8).unwrap().as_str().unwrap().len()
        };
        assert_eq!(chars(4090), 8205, "main's DuckDb answers 8,205 chars");
        assert_eq!(chars(4091), 8207, "main's DuckDb answers 4,091 groups (4,097 levels)");
        // the args object and 6 levels more hold the innermost literal's type: 65,530 groups nest the MIR 65,536 levels
        assert_eq!(MAX_DEPTH, 65_536);
        assert_eq!(chars(MAX_DEPTH - 6), 25 + 2 * (MAX_DEPTH - 6));
        let past = dispatch(&spec, "query.render", &query(MAX_DEPTH - 5)).expect_err("65,537 levels are refused");
        assert_eq!(
            (past.class, past.message.as_str()),
            (
                "java.lang.StackOverflowError",
                "a MIR nests more than 65536 levels of JSON outside its types"
            ),
            "{past}"
        );
    });
}

/// THE OPS DIFFERENTIAL IS RED ON A MOVED ANSWER (no oracle needed): a line as the ops oracle holds it passes both the
/// direct call and the seam; the same line with Java's answer moved by one character, with a refusal's message moved,
/// and with an answer where Java refused, each fails both.
#[test]
fn the_ops_differential_is_red_on_a_moved_answer() {
    let run = |line: &str| {
        let mut tally = OpsTally::default();
        ops_line("planted:1", line, &mut tally);
        tally
    };
    let name = r#"{"dialect":"DuckDb","config":null,"fresh":true,"op":"physicalName","kind":"String","mir":"a","answer":{"ok":"a"}}"#;
    let refused = r#"{"dialect":"DuckDb","config":null,"fresh":true,"op":"catalogType","kind":"Args","mir":{"name":"c","dataType":"VARCHAR","logicalType":null,"precision":null,"scale":null,"notNull":false},"answer":{"throws":"com.legend.sql.DialectCapability","message":"a column of DuckDB type 'VARCHAR' cannot be declared in a Pure Database (its catalog names no canonical type)"}}"#;
    for line in [name, refused] {
        let tally = run(line);
        assert!(tally.different.is_empty(), "{:?}", tally.different);
        let n = tally.ops.values().next().unwrap();
        assert_eq!(
            (n[0], n[1], n[2]),
            (1, 1, 1),
            "one line, identical directly and through the seam"
        );
    }
    for moved in [
        name.replace(r#"{"ok":"a"}"#, r#"{"ok":"b"}"#),
        refused.replace("names no canonical type", "names no canonical types"),
        refused.replace("com.legend.sql.DialectCapability", "java.lang.IllegalStateException"),
        name.replace(
            r#"{"ok":"a"}"#,
            r#"{"throws":"java.lang.IllegalArgumentException","message":"a"}"#,
        ),
    ] {
        let tally = run(&moved);
        assert_eq!(
            tally.different.len(),
            2,
            "a moved answer is red directly and through the seam: {moved}"
        );
        let n = tally.ops.values().next().unwrap();
        assert_eq!((n[1], n[2]), (0, 0));
    }
}
