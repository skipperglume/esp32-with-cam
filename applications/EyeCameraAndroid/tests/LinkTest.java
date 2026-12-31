package local.eye;

import java.io.*;
import java.util.Arrays;

public class LinkTest {
    public static void main(String[] args) throws Exception {
        byte[] image = {-1,-40,10,0,-1,-39};
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        data.write("OK\r\nJPEG 6\n".getBytes("US-ASCII"));
        data.write(image);
        data.write("JPEG 999999\nERR capture failed\nJPEG 8\n".getBytes("US-ASCII"));
        data.write(image);
        ByteArrayOutputStream sent = new ByteArrayOutputStream();
        CameraLink camera = new CameraLink(new ByteArrayInputStream(data.toByteArray()), sent);
        if (!camera.command("INFO").equals("OK") || !Arrays.equals(image,camera.frame()))
            throw new AssertionError();
        if (!sent.toString("US-ASCII").equals("INFO\nSNAP\n")) throw new AssertionError();
        for (int i = 0; i < 3; i++) {
            try { camera.frame(); throw new AssertionError(); }
            catch (IOException expected) {}
        }
        data.reset();
        sent.reset();
        String header = "{\"jpeg_bytes\":6,\"count\":0,\"faces\":[]}";
        for (int i = 0; i < 2; i++) {
            data.write((header + "\r\n").getBytes("US-ASCII"));
            data.write(image);
        }
        camera = new CameraLink(new ByteArrayInputStream(data.toByteArray()), sent);
        for (int i = 0; i < 2; i++) {
            if (!header.equals(camera.command("DETECT JPEG")) ||
                    !Arrays.equals(image, camera.readJpeg(6))) throw new AssertionError();
        }
        if (!sent.toString("US-ASCII").equals("DETECT JPEG\nDETECT JPEG\n")) throw new AssertionError();
        System.out.println("Camera protocol checks passed");
    }
}
