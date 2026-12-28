package vn.custom.sysui;

import android.os.IBinder;

// Chạy bằng app_process dưới quyền shell (Shizuku): đổi chế độ chuông giống bảng âm lượng, không kéo theo "Không làm phiền"
public class Ringer {
    public static void main(String[] args) {
        try {
            Object binder = Class.forName("android.os.ServiceManager").getMethod("getService", String.class).invoke(null, "audio");
            Object audio = Class.forName("android.media.IAudioService$Stub").getMethod("asInterface", IBinder.class).invoke(null, binder);
            Class.forName("android.media.IAudioService").getMethod("setRingerModeInternal", int.class, String.class)
                    .invoke(audio, Integer.parseInt(args[0]), "com.android.systemui");
            System.out.println("OK");
        } catch (Throwable e) {
            System.out.println(e.getCause() != null ? e.getCause() : e);
        }
    }
}
