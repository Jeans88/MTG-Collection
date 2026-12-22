package de.jens.magiccollection;

import android.app.Application;
import android.content.SharedPreferences;
import android.util.Log;

import java.io.PrintWriter;
import java.io.StringWriter;

public class App extends Application {
    static final String PREFS = "crashlog";
    static final String KEY_LAST_CRASH = "last_crash";

    @Override
    public void onCreate() {
        super.onCreate();
        L10n.init(this); // app language, English by default (v1.24)
        // Remember the stack trace of a fatal crash so the next launch can
        // show it in the UI instead of failing silently.
        final Thread.UncaughtExceptionHandler previous =
                Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            try {
                StringWriter sw = new StringWriter();
                error.printStackTrace(new PrintWriter(sw));
                SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
                prefs.edit().putString(KEY_LAST_CRASH, sw.toString()).commit();
            } catch (Throwable ignored) {
            }
            Log.e("MagicCollection", "Uncaught exception", error);
            if (previous != null) {
                previous.uncaughtException(thread, error);
            } else {
                System.exit(2);
            }
        });
    }
}
