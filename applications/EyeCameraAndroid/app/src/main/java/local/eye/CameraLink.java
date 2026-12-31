package local.eye;

import java.io.*;
import java.nio.charset.StandardCharsets;

final class CameraLink {
    private final DataInputStream input;
    private final OutputStream output;

    CameraLink(InputStream in, OutputStream out) {
        input = new DataInputStream(new BufferedInputStream(in));
        output = out;
    }

    String command(String request) throws IOException {
        output.write((request + "\n").getBytes(StandardCharsets.US_ASCII));
        output.flush();
        StringBuilder line = new StringBuilder();
        while (line.length() < 2048) {
            int b = input.read();
            if (b < 0) throw new EOFException("Camera disconnected");
            if (b == '\n') {
                String reply = line.toString().trim();
                if (reply.startsWith("ERR ")) throw new IOException(reply);
                return reply;
            }
            line.append((char)b);
        }
        throw new IOException("Header too long");
    }

    byte[] frame() throws IOException {
        String header = command("SNAP");
        if (!header.matches("JPEG [0-9]{1,6}")) throw new IOException("Invalid JPEG header");
        int length = Integer.parseInt(header.substring(5));
        return readJpeg(length);
    }

    byte[] readJpeg(int length) throws IOException {
        if (length < 4 || length > 512000) throw new IOException("Invalid image length");
        byte[] bytes = new byte[length];
        input.readFully(bytes);
        if (bytes[0] != -1 || bytes[1] != -40 || bytes[length-2] != -1 || bytes[length-1] != -39)
            throw new IOException("Invalid JPEG data");
        return bytes;
    }
}
