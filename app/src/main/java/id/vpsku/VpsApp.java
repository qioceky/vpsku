package id.vpsku;

import android.app.Application;
import android.os.Build;

import java.io.File;
import java.io.FileWriter;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class VpsApp extends Application {
    @Override public void onCreate() {
        super.onCreate();
        Engine.init(this);
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, err) -> {
            try {
                StringWriter sw = new StringWriter();
                err.printStackTrace(new PrintWriter(sw));
                String stamp = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date());
                try (FileWriter fw = new FileWriter(new File(getFilesDir(), "crash.log"), true)) {
                    fw.write("[" + stamp + "] VPSKu 0.1.0 Android " + Build.VERSION.RELEASE
                            + " " + Build.MANUFACTURER + " " + Build.MODEL
                            + " thread=" + thread.getName() + "\n" + sw + "\n");
                }
            } catch (Throwable ignored) {}
            if (prev != null) prev.uncaughtException(thread, err);
        });
    }
}
