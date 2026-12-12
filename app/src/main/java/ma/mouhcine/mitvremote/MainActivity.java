package ma.mouhcine.mitvremote;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothHidDevice;
import android.bluetooth.BluetoothHidDeviceAppSdpSettings;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Le téléphone se déclare comme un clavier + télécommande Bluetooth (profil HID).
 * La Mi TV / Mi Box le voit comme une vraie télécommande : aucune appli à installer sur la TV.
 */
@SuppressLint("MissingPermission")
public class MainActivity extends Activity {

    // ---- Identifiants de rapports HID ----
    private static final int ID_KEYBOARD = 1;
    private static final int ID_CONSUMER = 2;

    // ---- Codes clavier (HID Usage Page 0x07) ----
    private static final int K_RIGHT = 0x4F, K_LEFT = 0x50, K_DOWN = 0x51, K_UP = 0x52;
    private static final int K_ENTER = 0x28, K_BACKSPACE = 0x2A;
    private static final int MOD_SHIFT = 0x02;

    // ---- Codes "Consumer" (HID Usage Page 0x0C) ----
    private static final int C_POWER = 0x30, C_MENU = 0x40;
    private static final int C_HOME = 0x223, C_BACK = 0x224;
    private static final int C_VOL_UP = 0xE9, C_VOL_DOWN = 0xEA, C_MUTE = 0xE2;
    private static final int C_PLAY_PAUSE = 0xCD, C_NEXT = 0xB5, C_PREV = 0xB6;

    /** Descripteur HID : clavier (ID 1) + contrôle consommateur (ID 2). */
    private static final byte[] DESCRIPTOR = new byte[]{
            // Clavier
            0x05, 0x01, 0x09, 0x06, (byte) 0xA1, 0x01, (byte) 0x85, ID_KEYBOARD,
            0x05, 0x07, 0x19, (byte) 0xE0, 0x29, (byte) 0xE7, 0x15, 0x00, 0x25, 0x01,
            0x75, 0x01, (byte) 0x95, 0x08, (byte) 0x81, 0x02,             // modificateurs
            (byte) 0x95, 0x01, 0x75, 0x08, (byte) 0x81, 0x01,             // octet réservé
            (byte) 0x95, 0x06, 0x75, 0x08, 0x15, 0x00, 0x25, 0x65,
            0x05, 0x07, 0x19, 0x00, 0x29, 0x65, (byte) 0x81, 0x00,        // 6 touches
            (byte) 0xC0,
            // Consumer control
            0x05, 0x0C, 0x09, 0x01, (byte) 0xA1, 0x01, (byte) 0x85, ID_CONSUMER,
            0x15, 0x00, 0x26, (byte) 0xFF, 0x03, 0x19, 0x00, 0x2A, (byte) 0xFF, 0x03,
            0x75, 0x10, (byte) 0x95, 0x01, (byte) 0x81, 0x00,
            (byte) 0xC0
    };

    private static final int REQ_PERMS = 1, REQ_ENABLE = 2;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private BluetoothAdapter adapter;
    private BluetoothHidDevice hid;
    private BluetoothDevice host;
    private boolean registered;
    private TextView status;
    private SharedPreferences prefs;

    // ------------------------------------------------------------------ cycle de vie

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        status = findViewById(R.id.status);
        prefs = getSharedPreferences("remote", MODE_PRIVATE);

        findViewById(R.id.btnVisible).setOnClickListener(v -> makeDiscoverable());
        findViewById(R.id.btnConnect).setOnClickListener(v -> chooseTv());

        bindKeyboard(R.id.kUp, K_UP);
        bindKeyboard(R.id.kDown, K_DOWN);
        bindKeyboard(R.id.kLeft, K_LEFT);
        bindKeyboard(R.id.kRight, K_RIGHT);
        bindKeyboard(R.id.kOk, K_ENTER);
        bindKeyboard(R.id.kBackspace, K_BACKSPACE);

        bindConsumer(R.id.kPower, C_POWER);
        bindConsumer(R.id.kHome, C_HOME);
        bindConsumer(R.id.kBack, C_BACK);
        bindConsumer(R.id.kMenu, C_MENU);
        bindConsumer(R.id.kVolUp, C_VOL_UP);
        bindConsumer(R.id.kVolDown, C_VOL_DOWN);
        bindConsumer(R.id.kMute, C_MUTE);
        bindConsumer(R.id.kPlay, C_PLAY_PAUSE);
        bindConsumer(R.id.kNext, C_NEXT);
        bindConsumer(R.id.kPrev, C_PREV);

        EditText input = findViewById(R.id.textInput);
        findViewById(R.id.btnSendText).setOnClickListener(v -> {
            typeText(input.getText().toString());
            input.setText("");
        });

        if (hasPermissions()) initBluetooth();
        else requestPermissions(neededPermissions(), REQ_PERMS);
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (hid != null) {
            try { hid.unregisterApp(); } catch (Exception ignored) { }
            if (adapter != null) adapter.closeProfileProxy(BluetoothProfile.HID_DEVICE, hid);
        }
        super.onDestroy();
    }

    // ------------------------------------------------------------------ permissions

    private String[] neededPermissions() {
        if (Build.VERSION.SDK_INT >= 31) {
            return new String[]{Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_ADVERTISE};
        }
        return new String[0];
    }

    private boolean hasPermissions() {
        for (String p : neededPermissions()) {
            if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) return false;
        }
        return true;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == REQ_PERMS) {
            if (hasPermissions()) initBluetooth();
            else setStatus("❌ Autorise « Appareils à proximité » dans les paramètres de l'appli.");
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_ENABLE) {
            if (resultCode == RESULT_OK) initBluetooth();
            else setStatus("❌ Le Bluetooth doit être activé.");
        }
    }

    // ------------------------------------------------------------------ Bluetooth

    private void initBluetooth() {
        BluetoothManager bm = getSystemService(BluetoothManager.class);
        adapter = bm == null ? null : bm.getAdapter();
        if (adapter == null) {
            setStatus("❌ Pas de Bluetooth sur ce téléphone.");
            return;
        }
        if (!adapter.isEnabled()) {
            startActivityForResult(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), REQ_ENABLE);
            return;
        }
        setStatus("Démarrage du mode télécommande…");
        boolean ok = adapter.getProfileProxy(this, new BluetoothProfile.ServiceListener() {
            @Override
            public void onServiceConnected(int profile, BluetoothProfile proxy) {
                if (profile != BluetoothProfile.HID_DEVICE) return;
                hid = (BluetoothHidDevice) proxy;
                registerHid();
            }

            @Override
            public void onServiceDisconnected(int profile) {
                if (profile == BluetoothProfile.HID_DEVICE) {
                    hid = null;
                    host = null;
                    registered = false;
                    setStatus("Service Bluetooth arrêté.");
                }
            }
        }, BluetoothProfile.HID_DEVICE);
        if (!ok) setStatus("❌ Ce téléphone ne prend pas en charge le mode télécommande Bluetooth (HID).");
    }

    private void registerHid() {
        BluetoothHidDeviceAppSdpSettings sdp = new BluetoothHidDeviceAppSdpSettings(
                "Telecommande Mi TV", "Telecommande Bluetooth", "Mouhcine",
                BluetoothHidDevice.SUBCLASS1_COMBO, DESCRIPTOR);
        boolean ok = hid.registerApp(sdp, null, null, getMainExecutor(), callback);
        if (!ok) setStatus("❌ Enregistrement HID refusé par le téléphone (fonction désactivée par le fabricant ?).");
    }

    private final BluetoothHidDevice.Callback callback = new BluetoothHidDevice.Callback() {
        @Override
        public void onAppStatusChanged(BluetoothDevice pluggedDevice, boolean isRegistered) {
            registered = isRegistered;
            if (!isRegistered) {
                setStatus("Mode télécommande inactif.");
                return;
            }
            if (pluggedDevice != null) {
                hid.connect(pluggedDevice);
            } else {
                String last = prefs.getString("tv", null);
                if (last != null && BluetoothAdapter.checkBluetoothAddress(last)) {
                    setStatus("Reconnexion à la TV…");
                    hid.connect(adapter.getRemoteDevice(last));
                    return;
                }
                setStatus("✅ Prêt. Première fois : appuie sur « Rendre visible », puis sur la TV : "
                        + "Paramètres › Télécommandes et accessoires › Ajouter un accessoire.");
            }
        }

        @Override
        public void onConnectionStateChanged(BluetoothDevice device, int state) {
            if (state == BluetoothProfile.STATE_CONNECTED) {
                host = device;
                prefs.edit().putString("tv", device.getAddress()).apply();
                setStatus("🟢 Connecté à : " + name(device));
            } else if (state == BluetoothProfile.STATE_CONNECTING) {
                setStatus("Connexion à " + name(device) + "…");
            } else if (state == BluetoothProfile.STATE_DISCONNECTED) {
                if (host != null && host.equals(device)) host = null;
                setStatus("🔴 Déconnecté. Appuie sur « Connecter à la TV ».");
            }
        }

        @Override
        public void onGetReport(BluetoothDevice device, byte type, byte id, int bufferSize) {
            byte[] empty = new byte[id == ID_CONSUMER ? 2 : 8];
            hid.replyReport(device, type, id, empty);
        }
    };

    private void makeDiscoverable() {
        Intent i = new Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE);
        i.putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 120);
        startActivity(i);
        setStatus("📡 Téléphone visible 2 min. Sur la TV : Paramètres › Télécommandes et accessoires "
                + "› Ajouter un accessoire, puis choisis ce téléphone.");
    }

    private void chooseTv() {
        if (adapter == null || hid == null) {
            setStatus("Bluetooth pas prêt.");
            return;
        }
        Set<BluetoothDevice> bonded = adapter.getBondedDevices();
        final List<BluetoothDevice> list = new ArrayList<>(bonded);
        if (list.isEmpty()) {
            setStatus("Aucun appareil appairé. Utilise d'abord « Rendre visible ».");
            return;
        }
        String[] names = new String[list.size()];
        for (int i = 0; i < list.size(); i++) names[i] = name(list.get(i));
        new AlertDialog.Builder(this)
                .setTitle("Choisis ta TV")
                .setItems(names, (d, which) -> {
                    BluetoothDevice dev = list.get(which);
                    if (host != null && !host.equals(dev)) hid.disconnect(host);
                    hid.connect(dev);
                })
                .show();
    }

    private String name(BluetoothDevice d) {
        String n = d.getName();
        return n == null ? d.getAddress() : n;
    }

    // ------------------------------------------------------------------ envoi des touches

    private boolean ready() {
        if (hid != null && host != null) return true;
        setStatus("⚠️ Pas connecté à la TV.");
        return false;
    }

    private void sendKeyboard(int modifier, int code) {
        byte[] r = new byte[8];
        r[0] = (byte) modifier;
        r[2] = (byte) code;
        hid.sendReport(host, ID_KEYBOARD, r);
    }

    private void sendConsumer(int usage) {
        byte[] r = new byte[]{(byte) (usage & 0xFF), (byte) ((usage >> 8) & 0xFF)};
        hid.sendReport(host, ID_CONSUMER, r);
    }

    /** Touche maintenue = touche maintenue sur la TV (défilement continu). */
    @SuppressLint("ClickableViewAccessibility")
    private void bindKeyboard(int viewId, int code) {
        findViewById(viewId).setOnTouchListener((v, e) -> onKeyTouch(v, e,
                () -> sendKeyboard(0, code), () -> sendKeyboard(0, 0)));
    }

    @SuppressLint("ClickableViewAccessibility")
    private void bindConsumer(int viewId, int usage) {
        findViewById(viewId).setOnTouchListener((v, e) -> onKeyTouch(v, e,
                () -> sendConsumer(usage), () -> sendConsumer(0)));
    }

    private boolean onKeyTouch(View v, MotionEvent e, Runnable press, Runnable release) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                v.setPressed(true);
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                if (ready()) press.run();
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                v.setPressed(false);
                if (hid != null && host != null) release.run();
                return true;
            default:
                return true;
        }
    }

    /** Tape un texte (disposition clavier QWERTY US côté TV). */
    private void typeText(String text) {
        if (!ready() || text.isEmpty()) return;
        String clean = Normalizer.normalize(text, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        long t = 0;
        for (char c : clean.toCharArray()) {
            int[] k = charToKey(c);
            if (k == null) continue;
            final int mod = k[0], code = k[1];
            handler.postDelayed(() -> { if (host != null) sendKeyboard(mod, code); }, t);
            handler.postDelayed(() -> { if (host != null) sendKeyboard(0, 0); }, t + 25);
            t += 50;
        }
    }

    private static int[] charToKey(char c) {
        if (c >= 'a' && c <= 'z') return new int[]{0, 0x04 + (c - 'a')};
        if (c >= 'A' && c <= 'Z') return new int[]{MOD_SHIFT, 0x04 + (c - 'A')};
        if (c >= '1' && c <= '9') return new int[]{0, 0x1E + (c - '1')};
        switch (c) {
            case '0': return new int[]{0, 0x27};
            case ' ': return new int[]{0, 0x2C};
            case '-': return new int[]{0, 0x2D};
            case '_': return new int[]{MOD_SHIFT, 0x2D};
            case '=': return new int[]{0, 0x2E};
            case '+': return new int[]{MOD_SHIFT, 0x2E};
            case '.': return new int[]{0, 0x37};
            case ',': return new int[]{0, 0x36};
            case '/': return new int[]{0, 0x38};
            case '?': return new int[]{MOD_SHIFT, 0x38};
            case ';': return new int[]{0, 0x33};
            case ':': return new int[]{MOD_SHIFT, 0x33};
            case '\'': return new int[]{0, 0x34};
            case '"': return new int[]{MOD_SHIFT, 0x34};
            case '!': return new int[]{MOD_SHIFT, 0x1E};
            case '@': return new int[]{MOD_SHIFT, 0x1F};
            case '#': return new int[]{MOD_SHIFT, 0x20};
            case '&': return new int[]{MOD_SHIFT, 0x24};
            case '(': return new int[]{MOD_SHIFT, 0x26};
            case ')': return new int[]{MOD_SHIFT, 0x27};
            case '\n': return new int[]{0, K_ENTER};
            default: return null;
        }
    }

    private void setStatus(String s) {
        runOnUiThread(() -> status.setText(s));
    }
}
