package io.github.ezn24.droidcar.shizuku;

import android.os.IBinder;
import android.os.ParcelFileDescriptor;

// Our own shell process (uid 2000), started over wireless debugging instead of by Shizuku. A server of an older app
// version may answer a newer app, so methods are only ever appended.
interface IShellServer {
    // The app version (lastUpdateTime, seconds) it was started for.
    int version();
    int pid();
    // Runs `sh -c cmd`: the command's stdout, then 4 bytes with its exit code (see ShellFrame).
    ParcelFileDescriptor exec(String cmd, long timeoutMs);
    // Binders that outlive the app's process (the :car_input service): null once their process is gone.
    void keep(String key, IBinder binder);
    IBinder kept(String key);
    void exit();
}
