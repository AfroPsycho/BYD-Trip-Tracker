import android.os.IBinder;
import java.lang.reflect.Method;
/** Puts a task into one half of a split screen. */
public class Split {
    public static void main(String[] a) throws Exception {
        try {
            IBinder b = (IBinder) Class.forName("android.os.ServiceManager").getMethod("getService", String.class).invoke(null, "activity_task");
            Object s = Class.forName("android.app.IActivityTaskManager$Stub").getMethod("asInterface", IBinder.class).invoke(null, b);
            for (Method m : s.getClass().getMethods()) {
                if (m.getName().toLowerCase().contains("split")) System.out.println(m);
                if (!m.getName().equals("setTaskWindowingModeSplitScreenPrimary")) continue;
                Class<?>[] t = m.getParameterTypes(); Object[] v = new Object[t.length]; boolean first = true;
                for (int i = 0; i < t.length; i++) {
                    if (t[i] == int.class) { v[i] = first ? Integer.parseInt(a[0]) : 0; first = false; } else if (t[i] == boolean.class) v[i] = true;
                }
                System.out.println("-> " + m.invoke(s, v));
            }
        } catch (Throwable t) { Throwable c = t.getCause() == null ? t : t.getCause(); System.out.println("" + c); }
        System.exit(0);
    }
}
