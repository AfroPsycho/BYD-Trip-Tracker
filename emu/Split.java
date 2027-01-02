import android.os.IBinder;
/** Puts the app in front into one half of a split screen, as the long press on the recents button does. */
public class Split {
    public static void main(String[] a) throws Exception {
        IBinder b = (IBinder) Class.forName("android.os.ServiceManager").getMethod("getService", String.class).invoke(null, "statusbar");
        Object s = Class.forName("com.android.internal.statusbar.IStatusBarService$Stub").getMethod("asInterface", IBinder.class).invoke(null, b);
        s.getClass().getMethod("toggleSplitScreen").invoke(s); System.out.println("toggled");
    }
}
