package local.eye;

import android.app.*;
import android.content.*;
import android.hardware.usb.*;
import android.net.wifi.WifiNetworkSuggestion;
import android.os.Build;
import android.os.PersistableBundle;
import android.os.SystemClock;
import android.provider.Settings;
import android.widget.Toast;
import com.hoho.android.usbserial.driver.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class UsbSetup {
    private static final String ACTION = "local.eye.USB_PERMISSION";
    private static final Pattern INFO = Pattern.compile(
            "SSID: (ESP32-EYE-[!-~]{1,22})\\r?\\nPassword: ([ -~]{8,63})\\r?\\nCamera: (192\\.168\\.4\\.1:3333)\\r?\\n");
    private final Activity activity;
    private final UsbManager manager;
    private UsbSerialDriver pending;
    private Thread reader;
    private AlertDialog progress;

    UsbSetup(Activity activity) {
        this.activity = activity;
        manager = activity.getSystemService(UsbManager.class);
    }

    private void message(String text) {
        Toast.makeText(activity, text, Toast.LENGTH_LONG).show();
    }

    void connect() {
        if (reader != null || pending != null) return;
        if (manager == null) {
            message("USB host mode unavailable.");
            return;
        }
        List<UsbSerialDriver> devices = UsbSerialProber.getDefaultProber().findAllDrivers(manager);
        if (devices.size() != 1) {
            message(devices.isEmpty() ? "No USB serial device. Check the OTG adapter and data cable."
                    : "Connect only the ESP32-EYE serial adapter.");
            return;
        }
        UsbSerialDriver driver = devices.get(0);
        if (manager.hasPermission(driver.getDevice())) {
            read(driver);
            return;
        }
        IntentFilter filter = new IntentFilter(ACTION);
        if (Build.VERSION.SDK_INT >= 33)
            activity.registerReceiver(permission, filter, Context.RECEIVER_NOT_EXPORTED);
        else activity.registerReceiver(permission, filter);
        pending = driver;
        Intent intent = new Intent(ACTION).setPackage(activity.getPackageName());
        PendingIntent result = PendingIntent.getBroadcast(activity, driver.getDevice().getDeviceId(),
                intent, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_ONE_SHOT);
        try {
            manager.requestPermission(driver.getDevice(), result);
        } catch (RuntimeException e) {
            close();
            message("Could not request USB access. Reconnect the board.");
        }
    }

    private final BroadcastReceiver permission = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            UsbSerialDriver driver = pending;
            if (driver == null) return;
            activity.unregisterReceiver(this);
            pending = null;
            if (manager.hasPermission(driver.getDevice())) read(driver);
            else message("USB access denied or board disconnected. Tap Connect USB to retry.");
        }
    };

    void close() {
        if (pending != null) activity.unregisterReceiver(permission);
        pending = null;
        if (reader != null) reader.interrupt();
        reader = null;
        if (progress != null) progress.dismiss();
    }

    private void read(UsbSerialDriver driver) {
        progress = new AlertDialog.Builder(activity).setMessage("Reading ESP32-EYE Wi-Fi details…")
                .setOnCancelListener(dialog -> close()).show();
        reader = new Thread(() -> {
            Thread task = Thread.currentThread();
            Matcher info = null;
            try {
                info = query(driver);
            } catch (IOException | RuntimeException ignored) {
                // A detached device can fail during open, configuration or transfer.
            }
            Matcher result = info;
            activity.runOnUiThread(() -> {
                if (reader != task) return;
                reader = null;
                progress.dismiss();
                if (result == null) message("No camera details. Check USB power and WiFiCamera firmware, then retry.");
                else show(result.group(1), result.group(2), result.group(3));
            });
        }, "eye-usb");
        reader.start();
    }

    private Matcher query(UsbSerialDriver driver) throws IOException {
        UsbDeviceConnection connection = manager.openDevice(driver.getDevice());
        if (connection == null) return null;
        UsbSerialPort port = driver.getPorts().get(0);
        try {
            port.open(connection);
            port.setParameters(115200, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE);
            byte[] buffer = new byte[512];
            StringBuilder reply = new StringBuilder();
            long deadline = SystemClock.elapsedRealtime() + 12000;
            long next = 0;
            while (!Thread.currentThread().isInterrupted() && SystemClock.elapsedRealtime() < deadline) {
                if (SystemClock.elapsedRealtime() >= next) {
                    port.write(new byte[]{'i'}, 500);
                    next = SystemClock.elapsedRealtime() + 1500;
                }
                int count = port.read(buffer, 300);
                if (count <= 0) continue;
                reply.append(new String(buffer, 0, count, StandardCharsets.US_ASCII));
                Matcher match = INFO.matcher(reply);
                if (match.find()) return match;
                if (reply.length() > 2048) reply.delete(0, reply.length() - 512);
            }
            return null;
        } finally {
            if (port.isOpen()) port.close();
            else connection.close();
        }
    }

    private void show(String ssid, String password, String address) {
        AlertDialog details = new AlertDialog.Builder(activity)
                .setTitle(ssid)
                .setMessage("Password\n" + password + "\n\nCamera  " + address
                        + "\n\nDisconnect other devices from this network. Stay connected without internet, then tap Start.")
                .setNeutralButton("Copy password", null)
                .setNegativeButton("Close", null)
                .setPositiveButton("Connect Wi-Fi", null).show();
        details.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
            ClipData clip = ClipData.newPlainText("ESP32-EYE password", password);
            PersistableBundle extras = new PersistableBundle();
            extras.putBoolean("android.content.extra.IS_SENSITIVE", true);
            clip.getDescription().setExtras(extras);
            activity.getSystemService(ClipboardManager.class).setPrimaryClip(clip);
            if (Build.VERSION.SDK_INT < 33) message("Password copied");
        });
        details.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (Build.VERSION.SDK_INT >= 30) {
                ArrayList<WifiNetworkSuggestion> networks = new ArrayList<>();
                networks.add(new WifiNetworkSuggestion.Builder().setSsid(ssid)
                        .setWpa2Passphrase(password).build());
                try {
                    activity.startActivityForResult(new Intent(Settings.ACTION_WIFI_ADD_NETWORKS)
                            .putParcelableArrayListExtra(Settings.EXTRA_WIFI_NETWORK_LIST, networks), 42);
                    return;
                } catch (ActivityNotFoundException | SecurityException ignored) {
                    // Some devices provide only the Wi-Fi settings screen.
                }
            }
            activity.startActivity(new Intent(Settings.ACTION_WIFI_SETTINGS));
        });
    }
}
