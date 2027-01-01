package local.eye;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class UsbCredentials {
    private static final Pattern INFO = Pattern.compile(
            "(USB ROTATE 1\\r?\\n)?SSID: (ESP32-EYE-[!-~]{1,22})\\r?\\nPassword: ([ -~]{8,63})\\r?\\nCamera: (192\\.168\\.4\\.1:3333)\\r?\\n");
    final String ssid, password, address;
    final boolean canRotate;

    private UsbCredentials(Matcher m) {
        canRotate = m.group(1) != null;
        ssid = m.group(2);
        password = m.group(3);
        address = m.group(4);
    }

    static UsbCredentials find(CharSequence reply, UsbCredentials previous) {
        Matcher m = INFO.matcher(reply);
        while (m.find()) {
            UsbCredentials info = new UsbCredentials(m);
            if (previous == null || (previous.ssid.equals(info.ssid)
                    && !previous.password.equals(info.password))) return info;
        }
        return null;
    }
}
