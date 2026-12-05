package com.topjohnwu.magisk.bootstub;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Process;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.util.Log;

import java.io.FileDescriptor;
import java.io.IOException;
import java.nio.ByteBuffer;

public final class AuthorizationActivity extends Activity {
    private static final int DENY = 1;
    private static final int ALLOW_AND_REMEMBER = 4;
    private static final int SHELL_UID = 2000;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        try {
            respond(getIntent());
        } catch (ErrnoException | IOException e) {
            Log.w("MagiskBootStub", "Cannot respond to root request", e);
        } finally {
            finishAndRemoveTask();
        }
    }

    private void respond(Intent intent) throws ErrnoException, IOException {
        if (!Intent.ACTION_VIEW.equals(intent.getAction())
                || !"request".equals(intent.getStringExtra("action"))) {
            return;
        }
        int uid = intent.getIntExtra("uid", -1);
        int pid = intent.getIntExtra("pid", -1);
        String fifo = intent.getStringExtra("fifo");
        String name = "/.magisk/su_request_" + pid;
        if (pid <= 0 || (!("/debug_ramdisk" + name).equals(fifo) && !("/sbin" + name).equals(fifo))) {
            return;
        }
        // The daemon opens the reader before launching this non-exported activity.
        int flags = OsConstants.O_WRONLY | OsConstants.O_CLOEXEC | OsConstants.O_NOFOLLOW
                | OsConstants.O_NONBLOCK;
        FileDescriptor pipe = Os.open(fifo, flags, 0);
        try {
            var info = Os.fstat(pipe);
            if (!OsConstants.S_ISFIFO(info.st_mode)
                    || info.st_uid != Process.myUid()
                    || (info.st_mode & 0777) != 0600) {
                return;
            }
            boolean eligible = uid == SHELL_UID || (uid >= 10000 && uid <= 19999);
            int response = eligible ? ALLOW_AND_REMEMBER : DENY;
            byte[] reply = ByteBuffer.allocate(Integer.BYTES).putInt(response).array();
            Os.write(pipe, reply, 0, reply.length);
        } finally {
            Os.close(pipe);
        }
    }
}
