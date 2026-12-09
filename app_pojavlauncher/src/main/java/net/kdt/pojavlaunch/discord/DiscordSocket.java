package net.kdt.pojavlaunch.discord;

import android.util.Base64;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.security.SecureRandom;

import javax.net.SocketFactory;
import javax.net.ssl.SSLSocket;

/**
 * A minimal RFC 6455 WebSocket client over TLS, with just enough of the
 * protocol for the Discord Gateway: text frames, fragmentation, ping/pong
 * and a clean close handshake. No external dependency — the launcher only
 * ships what it needs.
 */
final class DiscordSocket {

    interface Listener {
        void onOpen();
        void onMessage(String text);
        void onClose(int code, String reason);
        void onFailure(Throwable t);
    }

    private static final String HOST = "gateway.discord.gg";
    private static final String PATH = "/?v=10&encoding=json";

    private static final int OP_CONTINUATION = 0x0;
    private static final int OP_TEXT = 0x1;
    private static final int OP_CLOSE = 0x8;
    private static final int OP_PING = 0x9;
    private static final int OP_PONG = 0xA;

    private volatile SSLSocket mSocket;
    private volatile InputStream mIn;
    private volatile OutputStream mOut;
    private final Object mWriteLock = new Object();
    private final Listener mListener;
    private volatile boolean mClosedByUs = false;
    private final ByteArrayOutputStream mFragmentBuffer = new ByteArrayOutputStream();
    private boolean mFragmentIsText = false;

    DiscordSocket(Listener listener) {
        mListener = listener;
    }

    void connect() throws IOException {
        SSLSocket socket = (SSLSocket) SocketFactory.getDefault().createSocket();
        socket.setTcpNoDelay(true);
        socket.connect(new InetSocketAddress(HOST, 443), 10000);
        socket.startHandshake();
        mSocket = socket;
        mIn = socket.getInputStream();
        mOut = socket.getOutputStream();

        String key = Base64.encodeToString(randomKey(), Base64.NO_WRAP);
        String handshake =
                "GET " + PATH + " HTTP/1.1\r\n" +
                "Host: " + HOST + "\r\n" +
                "Upgrade: websocket\r\n" +
                "Connection: Upgrade\r\n" +
                "Sec-WebSocket-Key: " + key + "\r\n" +
                "Sec-WebSocket-Version: 13\r\n" +
                "User-Agent: EvaraLauncher/1.0\r\n" +
                "\r\n";
        mOut.write(handshake.getBytes("UTF-8"));
        mOut.flush();

        String response = readHttpHeaders(mIn);
        if (!response.contains(" 101 ")) {
            throw new IOException("WebSocket upgrade refused: " + firstLine(response));
        }
        mListener.onOpen();
    }

    /** Runs the receive loop until the socket dies. Blocks the calling thread. */
    void runLoop() {
        try {
            while (true) {
                int opcode = readFrame();
                if (opcode == OP_CLOSE) {
                    int code = -1;
                    String reason = "";
                    byte[] payload = mFragmentBuffer.toByteArray();
                    mFragmentBuffer.reset();
                    if (payload.length >= 2) {
                        code = ((payload[0] & 0xFF) << 8) | (payload[1] & 0xFF);
                        if (payload.length > 2) reason = new String(payload, 2, payload.length - 2, "UTF-8");
                    }
                    sendCloseFrame(code);
                    mListener.onClose(code, reason);
                    return;
                }
                String text = null;
                if ((opcode == OP_TEXT || opcode == OP_CONTINUATION) && mFragmentIsText) {
                    byte[] payload = mFragmentBuffer.toByteArray();
                    mFragmentBuffer.reset();
                    text = new String(payload, "UTF-8");
                } else {
                    mFragmentBuffer.reset();
                }
                if (text != null) mListener.onMessage(text);
            }
        } catch (Throwable t) {
            if (!mClosedByUs) mListener.onFailure(t);
        }
    }

    void close() {
        mClosedByUs = true;
        try { sendCloseFrame(1000); } catch (Throwable ignored) {}
        try { if (mSocket != null) mSocket.close(); } catch (Throwable ignored) {}
    }

    private static byte[] randomKey() {
        byte[] key = new byte[16];
        new SecureRandom().nextBytes(key);
        return key;
    }

    private static String firstLine(String response) {
        int idx = response.indexOf('\n');
        return idx < 0 ? response.trim() : response.substring(0, idx).trim();
    }

    private static String readHttpHeaders(InputStream in) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        int state = 0;
        while (state < 4) {
            int b = in.read();
            if (b < 0) throw new IOException("Connection closed during handshake");
            buffer.write(b);
            switch (state) {
                case 0: state = (b == '\r') ? 1 : 0; break;
                case 1: state = (b == '\n') ? 2 : 0; break;
                case 2: state = (b == '\r') ? 3 : 0; break;
                case 3: state = (b == '\n') ? 4 : 0; break;
            }
        }
        return buffer.toString("UTF-8");
    }

    /** Reads one complete (possibly fragmented) frame. Returns the opcode of the first fragment. */
    private int readFrame() throws IOException {
        mFragmentBuffer.reset();
        int opcode = -1;
        boolean fin = false;
        while (!fin) {
            int b0 = mIn.read();
            if (b0 < 0) throw new IOException("Stream closed");
            int b1 = mIn.read();
            if (b1 < 0) throw new IOException("Stream closed");
            boolean frameFin = (b0 & 0x80) != 0;
            int frameOp = b0 & 0x0F;
            boolean masked = (b1 & 0x80) != 0;
            long length = b1 & 0x7F;
            if (length == 126) {
                length = ((long) (mIn.read() & 0xFF)) << 8 | (mIn.read() & 0xFF);
            } else if (length == 127) {
                length = 0;
                for (int i = 0; i < 8; i++) length = (length << 8) | (mIn.read() & 0xFF);
            }
            if (length > Integer.MAX_VALUE - 8) throw new IOException("Frame too large");
            if (opcode == -1) opcode = frameOp;

            byte[] maskKey = null;
            if (masked) {
                maskKey = new byte[4];
                readFully(maskKey);
            }
            byte[] payload = new byte[(int) length];
            readFully(payload);
            if (maskKey != null) {
                for (int i = 0; i < payload.length; i++) payload[i] ^= maskKey[i & 3];
            }
            mFragmentBuffer.write(payload);
            fin = frameFin;
            if (frameOp == OP_TEXT) mFragmentIsText = true;
            else if (frameOp == OP_CONTINUATION && opcode == -1) mFragmentIsText = false;
        }
        if (opcode == OP_PING) {
            byte[] payload = mFragmentBuffer.toByteArray();
            mFragmentBuffer.reset();
            sendFrame(OP_PONG, payload);
            return readFrame();
        }
        if (opcode == OP_TEXT) mFragmentIsText = true;
        return opcode;
    }

    private void readFully(byte[] buffer) throws IOException {
        int off = 0;
        while (off < buffer.length) {
            int read = mIn.read(buffer, off, buffer.length - off);
            if (read < 0) throw new IOException("Stream closed mid-frame");
            off += read;
        }
    }

    void sendText(String text) throws IOException {
        sendFrame(OP_TEXT, text.getBytes("UTF-8"));
    }

    private void sendCloseFrame(int code) throws IOException {
        byte[] payload = new byte[]{(byte) (code >> 8), (byte) code};
        try {
            sendFrame(OP_CLOSE, payload);
        } catch (Throwable ignored) {}
    }

    private void sendFrame(int opcode, byte[] payload) throws IOException {
        OutputStream out = mOut;
        if (out == null) throw new IOException("Socket not connected");
        byte[] mask = randomKey();
        int headerSize = 2 + 4;
        int lengthField = 0;
        if (payload.length > 65535) headerSize += 8;
        else if (payload.length > 125) headerSize += 2;
        byte[] header = new byte[headerSize];
        header[0] = (byte) (0x80 | opcode);
        int index = 2;
        if (payload.length > 65535) {
            header[1] = (byte) (0x80 | 127);
            long len = payload.length;
            for (int i = 7; i >= 0; i--) header[index++] = (byte) (len >> (8 * i));
        } else if (payload.length > 125) {
            header[1] = (byte) (0x80 | 126);
            header[index++] = (byte) (payload.length >> 8);
            header[index++] = (byte) payload.length;
        } else {
            header[1] = (byte) (0x80 | payload.length);
        }
        System.arraycopy(mask, 0, header, index, 4);
        index += 4;

        byte[] masked = new byte[payload.length];
        for (int i = 0; i < payload.length; i++) masked[i] = (byte) (payload[i] ^ mask[i & 3]);

        synchronized (mWriteLock) {
            out.write(header, 0, index);
            out.write(masked);
            out.flush();
        }
    }
}
