package local.eye;

public final class UsbCredentialsTest {
    public static void main(String[] args) {
        String legacy = "SSID: ESP32-EYE-1234\nPassword: ABCDEFGH23456789\nCamera: 192.168.4.1:3333\n";
        String current = "USB ROTATE 1\n" + legacy;
        String next = current.replace("ABCDEFGH", "HGFEDCBA");
        UsbCredentials old = UsbCredentials.find(legacy, null);
        UsbCredentials ready = UsbCredentials.find(current.replace("\n", "\r\n"), null);
        if (old.canRotate || !ready.canRotate || !ready.password.equals(old.password))
            throw new AssertionError("Capability detection failed");
        if (UsbCredentials.find(current, ready) != null ||
                UsbCredentials.find(next.replace("EYE-1234", "EYE-5678"), ready) != null ||
                UsbCredentials.find(next.substring(0, next.length() - 1), ready) != null)
            throw new AssertionError("Accepted stale, unrelated or incomplete credentials");
        UsbCredentials after = UsbCredentials.find(current + "boot\n" + next, ready);
        if (!after.password.equals("HGFEDCBA23456789") || !after.canRotate)
            throw new AssertionError("Restart verification failed");
        System.out.println("USB credential checks passed");
    }
}
