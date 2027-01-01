package planner;

import java.io.InputStream;

import org.teavm.jso.JSMethod;
import org.teavm.jso.JSObject;

/**
 * A FILE THE PAGE HOLDS, read here a piece at a time and held here no more than a piece: each character of a piece is one
 * of the file's bytes. A text, since one crosses into the module whole, where an array crosses a value at a time (80 ns a
 * byte, measured).
 */
final class PageFile extends InputStream {

    /** The file as the page gives it: its next piece, or null where there is none. */
    public interface Pieces extends JSObject {
        @JSMethod
        String next();
    }

    private final Pieces pieces;
    private String piece = "";
    private int at;

    PageFile(Pieces pieces) {
        this.pieces = pieces;
    }

    @Override
    public int read() {
        byte[] one = new byte[1];
        return read(one, 0, 1) < 0 ? -1 : one[0] & 0xff;
    }

    @Override
    public int read(byte[] into, int from, int length) {
        while (piece != null && at == piece.length()) {
            piece = pieces.next();
            at = 0;
        }
        if (piece == null) {
            return -1;
        }
        int read = Math.min(length, piece.length() - at);
        for (int i = 0; i < read; i++) {
            into[from + i] = (byte) piece.charAt(at + i);
        }
        at += read;
        return read;
    }
}
