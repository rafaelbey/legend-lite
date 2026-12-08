package spike;

import static java.lang.foreign.ValueLayout.JAVA_BYTE;

import com.legend.arrowipc.ArrowField;
import com.legend.arrowipc.ArrowIpc;
import com.legend.arrowipc.FlatBuilder;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.foreign.MemorySegment;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.zip.CRC32;

/**
 * Two ways to frame a batch of C data buffers as an Arrow IPC record batch message.
 * <ul>
 *   <li><b>copy</b>: the repository's own writer as it is ({@code //arrow_ipc}'s {@code ArrowIpc.recordBatch}), which
 *       takes heap {@code byte[]} buffers: each foreign buffer is copied out ({@code MemorySegment.toArray}), the
 *       writer copies it into its body stream, the body into the message, and the message comes back as one array.</li>
 *   <li><b>lengths</b>: a spike-local framer (what the plan's P2 item 4 would add to {@code //arrow_ipc}): the record
 *       batch's FlatBuffers header built from the buffers' lengths alone, with the same {@code FlatBuilder} calls in
 *       the same order as {@code ArrowIpc.recordBatch}, then each foreign buffer handed to the sink as it is.</li>
 * </ul>
 * Both write the same bytes (checked: the two files compare equal, and so do their CRCs).
 */
public final class Frames {

    /** Where IPC bytes go. Every sink reads each byte once (a CRC, or a file write). */
    public interface Sink {
        void bytes(byte[] b, int off, int len);

        default void bytes(byte[] b) {
            bytes(b, 0, b.length);
        }

        void segment(MemorySegment s);

        long count();
    }

    /** Counts and CRCs every byte (the scorecard's {@code Counting} sink, extended to foreign memory). */
    public static final class CrcSink implements Sink {
        final CRC32 crc = new CRC32();
        long count;

        public void bytes(byte[] b, int off, int len) {
            crc.update(b, off, len);
            count += len;
        }

        public void segment(MemorySegment s) {
            crc.update(s.asByteBuffer());
            count += s.byteSize();
        }

        public long count() {
            return count;
        }

        public long crc() {
            return crc.getValue();
        }
    }

    /** Writes to a file through a channel: a foreign segment is written from its own memory. */
    public static final class FileSink implements Sink, AutoCloseable {
        final FileChannel ch;
        long count;

        public FileSink(Path p) throws IOException {
            ch = FileChannel.open(p, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING,
                    StandardOpenOption.WRITE);
        }

        void all(ByteBuffer b) {
            try {
                while (b.hasRemaining()) count += ch.write(b);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        public void bytes(byte[] b, int off, int len) {
            all(ByteBuffer.wrap(b, off, len));
        }

        public void segment(MemorySegment s) {
            all(s.asByteBuffer());
        }

        public long count() {
            return count;
        }

        public void close() throws IOException {
            ch.close();
        }
    }

    public static byte[] schemaMessage(List<CData.Column> cols) {
        List<ArrowField> fields = new ArrayList<>();
        for (CData.Column c : cols) fields.add(new ArrowField(c.name(), c.type(), c.nullable()));
        return ArrowIpc.schema(fields, Map.of());
    }

    /** The repository's writer, as it is: every buffer copied to the heap first. */
    public static void copyFramed(long rows, CData.ColumnBuffers[] cols, Sink sink) {
        ArrowIpc.Layout layout = new ArrowIpc.Layout();
        for (CData.ColumnBuffers c : cols) {
            layout.node(c.length(), c.nulls());
            for (MemorySegment b : c.buffers()) layout.buffer(b.byteSize() == 0 ? new byte[0] : b.toArray(JAVA_BYTE));
        }
        sink.bytes(ArrowIpc.recordBatch(rows, layout, Map.of()));
    }

    static final byte[] ZEROS = new byte[8];
    static final short V5 = 4;
    static final byte RECORD_BATCH = 3;

    static long pad8(long n) {
        return (n + 7) & ~7L;
    }

    /** The header from lengths; each buffer written from where the producer left it (no copy in Java). */
    public static void lengthsFramed(long rows, CData.ColumnBuffers[] cols, Sink sink) {
        int nbuf = 0;
        for (CData.ColumnBuffers c : cols) nbuf += c.buffers().length;
        long[] offsets = new long[nbuf], lengths = new long[nbuf];
        long body = 0;
        int k = 0;
        for (CData.ColumnBuffers c : cols) {
            for (MemorySegment b : c.buffers()) {
                offsets[k] = body;
                lengths[k] = b.byteSize();
                body += pad8(b.byteSize());
                k++;
            }
        }
        long[] nl = new long[cols.length], nn = new long[cols.length];
        for (int i = 0; i < cols.length; i++) {
            nl[i] = cols[i].length();
            nn[i] = cols[i].nulls();
        }
        // ArrowIpc.recordBatch's calls, in its order
        FlatBuilder b = new FlatBuilder();
        int nv = b.longPairs(nl, nn), bv = b.longPairs(offsets, lengths);
        b.startTable(5);
        b.fieldLong(0, rows);
        b.fieldOffset(1, nv);
        b.fieldOffset(2, bv);
        int batch = b.endTable();
        // ArrowIpc.message(b, RECORD_BATCH, batch, body, 0)
        b.startTable(5);
        b.fieldLong(3, body);
        b.fieldOffset(2, batch);
        b.fieldShort(0, V5);
        b.fieldByte(1, RECORD_BATCH);
        byte[] metadata = b.finish(b.endTable());
        // ArrowIpc.frame's head, metadata and its padding; then the body from the buffers themselves
        int padded = (int) pad8(8 + metadata.length) - 8;
        byte[] head = new byte[8 + padded];
        ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN).putInt(-1).putInt(padded).put(metadata);
        sink.bytes(head);
        for (CData.ColumnBuffers c : cols) {
            for (MemorySegment s : c.buffers()) {
                long len = s.byteSize();
                if (len > 0) sink.segment(s);
                int pad = (int) (pad8(len) - len);
                if (pad > 0) sink.bytes(ZEROS, 0, pad);
            }
        }
    }
}
