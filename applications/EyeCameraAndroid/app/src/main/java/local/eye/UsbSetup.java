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
import android.widget.Button;

final class UsbSetup {
    private static final String ACTION = "local.eye.USB_PERMISSION";
    private final Activity activity;
    private final UsbManager manager;
    private UsbSerialDriver pending;
    private Thread reader;
    private AlertDialog progress;

    private AlertDialog details, confirm;
    private UsbDevice attached;
    private final BroadcastReceiver detach = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            UsbDevice device = intent.getParcelableExtra(UsbManager.EXTRA_DEVICE);
            if (device != null && device.equals(attached)) {
                close();
                message("USB disconnected. Reconnect and read the current password.");
            }
        }
    };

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
        if (attached != null) activity.unregisterReceiver(detach);
        attached = null;
        if (confirm != null) confirm.dismiss();
        if (details != null) details.dismiss();
        if (pending != null) activity.unregisterReceiver(permission);
        pending = null;
        if (reader != null) reader.interrupt();
        reader = null;
        if (progress != null) progress.dismiss();
    }

    private void read(UsbSerialDriver driver) {
        close();
        attached = driver.getDevice();
        activity.registerReceiver(detach, new IntentFilter(UsbManager.ACTION_USB_DEVICE_DETACHED));
        exchange(driver, null);
    }

    private void exchange(UsbSerialDriver driver, UsbCredentials previous) {
        progress = new AlertDialog.Builder(activity).setMessage(previous == null
                ? "Reading ESP32-EYE Wi-Fi details…" : "Changing password and waiting for restart…")
                .setOnCancelListener(dialog -> close()).show();
        reader = new Thread(() -> {
            Thread task = Thread.currentThread();
            UsbCredentials info = null;
            try {
                info = query(driver, previous);
            } catch (IOException | RuntimeException ignored) {
                // A detached device can fail during open, configuration or transfer.
            }
            UsbCredentials result = info;
            activity.runOnUiThread(() -> {
                if (reader != task) return;
                reader = null;
                progress.dismiss();
                if (result == null || !manager.hasPermission(driver.getDevice())) {
                    close();
                    message(previous == null ? "No camera details. Check USB power and firmware."
                            : "Change unconfirmed. Tap Connect USB to read the current password.");
                } else show(driver, result, previous != null);
            });
        }, "eye-usb");
        reader.start();
    }

    private UsbCredentials query(UsbSerialDriver driver, UsbCredentials previous) throws IOException {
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
            boolean sent = false;
            while (!Thread.currentThread().isInterrupted() && SystemClock.elapsedRealtime() < deadline) {
                if (SystemClock.elapsedRealtime() >= next) {
                    port.write(new byte[]{'i'}, 500);
                    next = SystemClock.elapsedRealtime() + 1500;
                }
                int count = port.read(buffer, 300);
                if (count <= 0) continue;
                reply.append(new String(buffer, 0, count, StandardCharsets.US_ASCII));
                if (reply.indexOf("ERR USB ROTATE") >= 0) return null;
                UsbCredentials info = UsbCredentials.find(reply, sent ? previous : null);
                if (info != null) {
                    if (previous == null || sent) return info;
                    if (!info.canRotate || !previous.ssid.equals(info.ssid)
                            || !previous.password.equals(info.password)
                            || Thread.currentThread().isInterrupted()) return null;
                    port.write("ROTATE WIFI\n".getBytes(StandardCharsets.US_ASCII), 500);
                    sent = true;
                    reply.setLength(0);
                    next = SystemClock.elapsedRealtime() + 2000;
                    deadline = next + 15000;
                }
                if (reply.length() > 2048) reply.delete(0, reply.length() - 512);
            }
            return null;
        } finally {
            if (port.isOpen()) port.close();
            else connection.close();
        }
    }

    private void show(UsbSerialDriver driver, UsbCredentials info, boolean changed) {
        String ssid = info.ssid, password = info.password, address = info.address;
        AlertDialog.Builder builder = new AlertDialog.Builder(activity);
        if (info.canRotate) {
            Button rotate = new Button(activity);
            rotate.setText("Generate new Wi-Fi password");
            builder.setView(rotate);
            rotate.setOnClickListener(v -> {
                confirm = new AlertDialog.Builder(activity)
                        .setTitle("Change camera password?")
                        .setMessage("The ESP32 will restart and disconnect all devices. The network name stays the same.")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Change password", (dialog, which) -> {
                            if (!driver.getDevice().equals(attached)) return;
                            details.dismiss();
                            exchange(driver, info);
                        }).show();
            });
        }
        details = builder
                .setTitle(ssid)
                .setMessage((changed ? "Password changed. Forget the old network in Wi-Fi settings if needed.\n\n" : "") + "Password\n" + password + "\n\nCamera  " + address
                        + "\n\nDisconnect other devices from this network. Stay connected without internet, then tap Start.")
                .setNeutralButton("Copy password", null)
                .setNegativeButton("Close", null)
                .setPositiveButton("Connect Wi-Fi", null).show();
        details.setOnDismissListener(dialog -> {
            if (dialog == details && reader == null && attached != null) {
                activity.unregisterReceiver(detach);
                attached = null;
            }
        });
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
