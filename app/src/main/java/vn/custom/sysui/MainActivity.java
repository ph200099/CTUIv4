package vn.custom.sysui;

import android.app.Activity;
import android.content.*;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.*;
import java.util.*;
import rikka.shizuku.Shizuku;

public class MainActivity extends Activity {
    static final String TILES = "rotate,dnd,torch,camera,location,saver,dark,shot,lock,power,gear,ringer,night,nfc,hotspot,datasaver,dim,invert,gray,cast,alarm,calc";
    static final String MAIN = "rotate,ringer,torch,dim,dnd,night,shot,lock";
    private LinearLayout box;
    private SharedPreferences ui;

    static String name(String id) {
        String[] ids = TILES.split(",");
        String[] names = {"Tự xoay", "Không làm phiền", "Đèn pin", "Máy ảnh", "Vị trí", "Tiết kiệm pin", "Nền tối",
                "Chụp màn hình", "Khóa máy", "Menu nguồn", "Cài đặt", "Âm thanh", "Ánh sáng đêm", "NFC", "Phát Wi-Fi", "Tiết kiệm data", "Siêu tối",
                "Đảo màu", "Chỉnh màu", "Truyền màn hình", "Báo thức", "Máy tính"};
        int i = Arrays.asList(ids).indexOf(id);
        return i < 0 ? id : names[i];
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        ui = getSharedPreferences("ui", 0);
        box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(48, 160, 48, 96);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(box);
        setContentView(scroll);
        build();
    }

    private void build() {
        box.removeAllViews();
        Uri self = Uri.parse("package:" + getPackageName());
        title("Quyền");
        go("Trợ năng", new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
        go("Chỉnh cài đặt", new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, self));
        go("Đọc thông báo", new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
        go("Thông tin app", new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, self));
        button(Shell.ready() ? "Shizuku: đã kết nối" : "Cấp quyền Shizuku", () -> {
            if (Shizuku.pingBinder()) Shizuku.requestPermission(1);
            else Toast.makeText(this, "Shizuku chưa chạy", Toast.LENGTH_SHORT).show();
        });
        button("Chặn bảng gốc: " + (ui.getInt("block", 0) == 1 ? "BẬT" : "TẮT"), () -> {
            if (!Shell.ready()) Toast.makeText(this, "Cần Shizuku", Toast.LENGTH_SHORT).show();
            else { put("block", 1 - ui.getInt("block", 0)); build(); }
        });
        title("Giao diện");
        String[] clocks = {"Mảnh", "Đậm", "Xếp dọc"};
        button("Đồng hồ: " + clocks[ui.getInt("clock", 0)], () -> { put("clock", (ui.getInt("clock", 0) + 1) % 3); build(); });
        String[] colors = {"Theo hình nền", "Xanh dương", "Xanh lá", "Cam", "Tím", "Hồng"};
        int[] values = {0, 0xFF0A84FF, 0xFF30D158, 0xFFFF9F0A, 0xFFBF5AF2, 0xFFFF375F};
        for (int i = 0; i < colors.length; i++) {
            int v = values[i];
            button((ui.getInt("accent", 0) == v ? "● " : "") + "Màu: " + colors[i], () -> { put("accent", v); build(); });
        }
        slider("Độ mờ nền", "blur", 0, 200, 130);
        slider("Độ tối nền", "dim", 0, 220, 80);
        slider("Độ đục kính", "fill", 0, 120, 30);
        slider("Viền sáng kính", "rim", 0, 255, 170);
        slider("Bo góc", "radius", 6, 45, 30);
        slider("Khoảng cách nút", "gap", 6, 20, 12);
        toggle("Hiện tên dưới nút", "labels");
        title("Chuyển động và cử chỉ");
        slider("Thời gian mở bảng (ms)", "dur", 220, 650, 380);
        slider("Độ nảy", "bounce", 0, 50, 18);
        slider("Độ sóng giữa các nút", "wave", 0, 16, 3);
        slider("Vùng vuốt thêm dưới thanh", "touch", 0, 80, 20);
        slider("Vùng kéo control center góc phải (dp, cần Shizuku)", "ccH", 0, 300, 160);
        CheckBox lk = new CheckBox(this);
        lk.setText("Dùng được trên màn hình khoá (thông báo vẫn ẩn)");
        lk.setChecked(ui.getInt("lockScreen", 1) == 1);
        lk.setOnCheckedChangeListener((v, on) -> put("lockScreen", on ? 1 : 0));
        box.addView(lk);
        slider("Vùng control center bên phải (%)", "ccZone", 25, 75, 50);
        toggle("Rung phản hồi", "haptic");
        toggle("Icon thông báo trên thanh", "nicons");
        toggle("Vuốt ở màn hình chính mở bảng này", "home");
        button("Màn hình chính mở: " + (ui.getInt("homeMode", 0) == 0 ? "Thông báo" : "Control Center"),
                () -> { put("homeMode", 1 - ui.getInt("homeMode", 0)); build(); });
        title("Điểm phát Wi-Fi (mật khẩu từ 8 ký tự)");
        field("Tên mạng", "apName", android.os.Build.MODEL);
        field("Mật khẩu (để trống sẽ tự tạo)", "apPass", "");
        title("Nút trên trang chính (bỏ chọn để chuyển sang Mở rộng, ↑ để đưa lên)");
        List<String> list = new ArrayList<>(Arrays.asList(ui.getString("main", MAIN).split(",")));
        list.remove("");
        List<String> all = new ArrayList<>(list);
        for (String t : TILES.split(",")) if (!all.contains(t)) all.add(t);
        for (String id : all) {
            int at = list.indexOf(id);
            More.App app = id.startsWith("app:") ? More.find(id) : null;
            LinearLayout row = new LinearLayout(this);
            CheckBox c = new CheckBox(this);
            c.setText(app != null ? app.label : name(id));
            c.setChecked(at >= 0);
            c.setOnCheckedChangeListener((v, on) -> { if (on) list.add(id); else list.remove(id); save(list); });
            row.addView(c, new LinearLayout.LayoutParams(0, -2, 1));
            if (at > 0) {
                Button up = new Button(this);
                up.setText("↑");
                up.setOnClickListener(v -> { Collections.swap(list, at, at - 1); save(list); });
                row.addView(up);
            }
            box.addView(row);
        }
        title("Chạy qua MacroDroid (bật cho nút không hoạt động)");
        for (String id : TILES.split(",")) {
            CheckBox c = new CheckBox(this);
            c.setText(name(id) + " · vn.custom.sysui." + id.toUpperCase(java.util.Locale.ROOT));
            c.setChecked(ui.getInt("md_" + id, id.equals("hotspot") ? 1 : 0) == 1);
            c.setOnCheckedChangeListener((v, on) -> put("md_" + id, on ? 1 : 0));
            box.addView(c);
        }
    }

    private void save(List<String> l) { ui.edit().putString("main", String.join(",", l)).apply(); build(); }
    private void put(String k, int v) { ui.edit().putInt(k, v).apply(); }
    private void field(String hint, String key, String def) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setSingleLine();
        e.setText(ui.getString(key, def));
        e.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) { ui.edit().putString(key, s.toString()).apply(); }
            public void afterTextChanged(android.text.Editable s) {}
        });
        box.addView(e);
    }
    private void title(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(20);
        t.setPadding(0, 36, 0, 12);
        box.addView(t);
    }
    private void button(String label, Runnable r) {
        Button b = new Button(this);
        b.setText(label);
        b.setOnClickListener(v -> r.run());
        box.addView(b);
    }
    private void go(String label, Intent i) { button(label, () -> startActivity(i)); }
    private void toggle(String label, String key) {
        Switch s = new Switch(this);
        s.setText(label);
        s.setChecked(ui.getInt(key, 1) == 1);
        s.setOnCheckedChangeListener((v, on) -> put(key, on ? 1 : 0));
        box.addView(s);
    }
    private void slider(String label, String key, int min, int max, int def) {
        TextView t = new TextView(this);
        t.setText(label);
        box.addView(t);
        SeekBar s = new SeekBar(this);
        s.setMin(min);
        s.setMax(max);
        s.setProgress(ui.getInt(key, def));
        s.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar b, int v, boolean u) {}
            public void onStartTrackingTouch(SeekBar b) {}
            public void onStopTrackingTouch(SeekBar b) { put(key, b.getProgress()); }
        });
        box.addView(s);
    }
}
