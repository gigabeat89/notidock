package local.droplet.poc;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.content.res.Resources;

import java.util.Locale;

/** Settings appearance shared with the PenDock palette. */
final class Appearance {
    static final String THEME = "theme";
    static final String LANGUAGE = "language";
    static final String SYSTEM = "system";
    static final String LIGHT = "light";
    static final String DARK = "dark";

    private Appearance() { }

    static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences("appearance", Context.MODE_PRIVATE);
    }

    static Context localize(Context context) {
        SharedPreferences prefs = preferences(context);
        Configuration override = new Configuration();
        String mode = prefs.getString(THEME, LIGHT);
        if (LIGHT.equals(mode) || DARK.equals(mode)) {
            override.uiMode = DARK.equals(mode) ? Configuration.UI_MODE_NIGHT_YES
                    : Configuration.UI_MODE_NIGHT_NO;
        }
        String language = prefs.getString(LANGUAGE, SYSTEM);
        Locale system = Resources.getSystem().getConfiguration().getLocales().get(0);
        if (SYSTEM.equals(language)) language = system != null ? system.getLanguage() : "en";
        override.setLocale("th".equals(language) ? Locale.forLanguageTag("th") : Locale.ENGLISH);
        return context.createConfigurationContext(override);
    }

    static boolean isDark(Context context) {
        return (context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
    }

    static final class Palette {
        final boolean dark;
        final int background, rail, surface, text, muted, border, accent, accentWash;
        final int onAccent, success, successWash;

        Palette(boolean dark) {
            this.dark = dark;
            background = pick(0xfff7f8fc, 0xff11151f);
            rail = pick(0xffeceff7, 0xff181e2b);
            surface = pick(0xffffffff, 0xff1b2232);
            text = pick(0xff1b2030, 0xfff1f4ff);
            muted = pick(0xff5b6479, 0xffa9b3ca);
            border = pick(0xffdfe4ef, 0xff30394d);
            accent = pick(0xff3454d1, 0xffaabaff);
            accentWash = pick(0xffe0e7ff, 0xff273456);
            onAccent = pick(0xffffffff, 0xff11151f);
            success = pick(0xff1b624e, 0xffa0e1c8);
            successWash = pick(0xffe2f1e9, 0xff23443e);
        }

        int pick(int light, int darkColor) {
            return dark ? darkColor : light;
        }
    }
}
