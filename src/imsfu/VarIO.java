package imsfu;

import java.io.IOException;
import java.io.OutputStream;

// Variable-length integer output and input.
public final class VarIO {
    private VarIO() {
    }

    public static final class Out extends OutputStream {
        private final OutputStream out;
        private final byte[] buf = new byte[1 << 16];
        private int n;
        private long pos;

        public Out(OutputStream out) {
            this.out = out;
        }

        public long pos() {
            return pos;
        }

        @Override
        public void write(int b) throws IOException {
            if (n == buf.length) {
                drain();
            }
            buf[n++] = (byte) b;
            pos++;
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            drain();
            out.write(b, off, len);
            pos += len;
        }

        private void drain() throws IOException {
            if (n > 0) {
                out.write(buf, 0, n);
                n = 0;
            }
        }

        public void varLong(long v) throws IOException {
            if (n + 10 > buf.length) {
                drain();
            }
            int start = n;
            while ((v & ~0x7FL) != 0) {
                buf[n++] = (byte) ((v & 0x7F) | 0x80);
                v >>>= 7;
            }
            buf[n++] = (byte) v;
            pos += n - start;
        }

        public void varInt(int v) throws IOException {
            varLong(v & 0xFFFFFFFFL);
        }

        public void fixLong(long v) throws IOException {
            for (int i = 7; i >= 0; i--) {
                write((int) (v >>> (8 * i)) & 0xFF);
            }
        }

        @Override
        public void flush() throws IOException {
            drain();
            out.flush();
        }

        @Override
        public void close() throws IOException {
            flush();
            out.close();
        }
    }

    public static final class In {
        private final byte[] b;
        private int p;

        public In(byte[] b) {
            this.b = b;
        }

        public In(byte[] b, int pos) {
            this.b = b;
            this.p = pos;
        }

        public long varLong() {
            long v = 0;
            int shift = 0;
            while (true) {
                int x = b[p++] & 0xFF;
                v |= (long) (x & 0x7F) << shift;
                if ((x & 0x80) == 0) {
                    return v;
                }
                shift += 7;
            }
        }

        public int varInt() {
            return (int) varLong();
        }

        public long fixLong() {
            long v = 0;
            for (int i = 0; i < 8; i++) {
                v = (v << 8) | (b[p++] & 0xFF);
            }
            return v;
        }
    }
}
