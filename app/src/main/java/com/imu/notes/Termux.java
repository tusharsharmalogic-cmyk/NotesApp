package com.imu.notes;

import android.content.*;
import android.os.Build;
import android.util.Base64;
import java.io.*;
import java.security.MessageDigest;

class Termux {
    static final String PERM = "com.termux.permission.RUN_COMMAND";

    static final String SCRIPT = String.join("\n",
        "export PATH=/data/data/com.termux/files/usr/bin:$PATH",
        "D=$HOME/notesapp; mkdir -p $D; cd $D",
        "if [ \"$(cat .ver 2>/dev/null)\" != \"$3\" ]; then",
        "  echo \"$1\" | base64 -d > n.py; echo \"$2\" | base64 -d > notes.html; echo \"$3\" > .ver",
        "  [ -f pid ] && grep -q n.py /proc/$(cat pid)/cmdline 2>/dev/null && kill $(cat pid) && sleep 1",
        "fi",
        "[ -f pid ] && grep -q n.py /proc/$(cat pid)/cmdline 2>/dev/null && exit 0",
        "find lock -maxdepth 0 -mmin +10 -exec rmdir {} \\; 2>/dev/null",
        "mkdir lock 2>/dev/null || exit 0",
        "if ! python -c 'import flask' 2>/dev/null; then",
        "  command -v python >/dev/null || pkg install -y python >>log 2>&1",
        "  command -v pip >/dev/null || pkg install -y python-pip >>log 2>&1",
        "  pip install flask >>log 2>&1",
        "fi",
        "rmdir lock",
        "echo $$ > pid",
        "exec python $D/n.py >>log 2>&1");

    static byte[] asset(Context c, String name) throws IOException {
        try (InputStream in = c.getAssets().open(name)) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
            return o.toByteArray();
        }
    }

    static String version(Context c) {
        try {
            MessageDigest m = MessageDigest.getInstance("SHA-1");
            m.update(asset(c, "n.py"));
            m.update(asset(c, "notes.html"));
            return Base64.encodeToString(m.digest(), Base64.NO_WRAP);
        } catch (Exception e) { throw new RuntimeException(e); }
    }

    /** n.py sync karta hai aur server band ho to chalu karta hai. */
    static void run(Context c) throws Exception {
        Intent i = new Intent("com.termux.RUN_COMMAND");
        i.setClassName("com.termux", "com.termux.app.RunCommandService");
        i.putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash");
        i.putExtra("com.termux.RUN_COMMAND_ARGUMENTS", new String[]{"-c", SCRIPT, "notes",
            Base64.encodeToString(asset(c, "n.py"), Base64.NO_WRAP),
            Base64.encodeToString(asset(c, "notes.html"), Base64.NO_WRAP),
            version(c)});
        i.putExtra("com.termux.RUN_COMMAND_BACKGROUND", true);
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
    }
}
