import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.os.*;
import java.io.*;

/** Stands in for BYD's AutoContainer and container service: logs the modes, and makes the cluster's display after 16 and 35. */
public class FakeCar extends Binder {
    static final String DIR = "/data/local/tmp/car/";
    static Context context; static Handler main; static VirtualDisplay display; static ImageReader reader; static Bitmap last; static int before = -1;
    static void log(String s) { try (FileWriter w = new FileWriter(DIR + "modes.txt", true)) { w.write(SystemClock.elapsedRealtime() + " " + s + "\n"); } catch (IOException e) { } }

    @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (code != 2) return super.onTransact(code, data, reply, flags);
        data.enforceInterface("android.os.IAutoContainer");
        int type = data.readInt(); final int mode = data.readInt();
        log("mode " + mode + " type " + type + " uid " + Binder.getCallingUid());
        main.post(() -> { if (mode == 35 && before == 16 && display == null && !new File(DIR + "nodisplay").exists()) main.postDelayed(FakeCar::make, 2000); before = mode; });
        reply.writeNoException(); reply.writeInt(0);
        return true;
    }

    static void make() {
        try {
            reader = ImageReader.newInstance(1920, 720, PixelFormat.RGBA_8888, 3);
            reader.setOnImageAvailableListener(r -> {
                try (Image i = r.acquireLatestImage()) {
                    if (i == null) return;
                    Image.Plane p = i.getPlanes()[0]; int w = p.getRowStride() / p.getPixelStride();
                    if (last == null || last.getWidth() != w) last = Bitmap.createBitmap(w, 720, Bitmap.Config.ARGB_8888);
                    last.copyPixelsFromBuffer(p.getBuffer());
                }
            }, main);
            DisplayManager dm = (DisplayManager) context.getSystemService(Context.DISPLAY_SERVICE);
            display = dm.createVirtualDisplay("fission_bg_xdjaVirtualSurface", 1920, 720, 320, reader.getSurface(),
                DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC | DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION | DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY);
            log("display " + display.getDisplay().getDisplayId());
        } catch (Throwable t) { log("no display: " + t); }
    }

    static void dump() {
        // "want" is made by the test; the picture is there once it is gone.
        File want = new File(DIR + "want");
        if (want.exists()) {
            if (last != null) try (FileOutputStream o = new FileOutputStream(DIR + "cluster.png")) { last.compress(Bitmap.CompressFormat.PNG, 100, o); } catch (IOException e) { log("" + e); }
            want.delete();
        }
        main.postDelayed(FakeCar::dump, 300);
    }

    public static void main(String[] a) throws Exception {
        Looper.prepareMainLooper();
        Class<?> at = Class.forName("android.app.ActivityThread"); Object t = at.getMethod("systemMain").invoke(null);
        context = (Context) at.getMethod("getSystemContext").invoke(t);
        main = new Handler(Looper.getMainLooper());
        FakeCar f = new FakeCar(); f.attachInterface(null, "android.os.IAutoContainer");
        Class.forName("android.os.ServiceManager").getMethod("addService", String.class, IBinder.class).invoke(null, "AutoContainer", f);
        log("ready"); dump(); Looper.loop();
    }
}
