package com.emasideproject.hyperrotate.privileged;

import android.os.RemoteException;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

public final class PrivilegedUserService extends IHyperRotateUserService.Stub {
    private static final String SETTINGS = "/system/bin/settings";
    private static final String SETTING_NAME = "hide_gesture_line";

    @Override
    public int setGestureLineHidden(int hidden) throws RemoteException {
        if (hidden != 0 && hidden != 1) return 2;
        return runSettings("put", Integer.toString(hidden));
    }

    @Override
    public String getGestureLineSetting() throws RemoteException {
        Process process = null;
        try {
            process = new ProcessBuilder(SETTINGS, "get", "global", SETTING_NAME)
                    .redirectErrorStream(true)
                    .start();
            String output = readOutput(process);
            int exitCode = process.waitFor();
            return exitCode == 0 ? output : "ERROR";
        } catch (IOException | InterruptedException exception) {
            if (process != null) process.destroy();
            if (exception instanceof InterruptedException) Thread.currentThread().interrupt();
            return "ERROR";
        }
    }

    private int runSettings(String operation, String value) {
        Process process = null;
        try {
            process = new ProcessBuilder(SETTINGS, operation, "global", SETTING_NAME, value)
                    .redirectErrorStream(true)
                    .start();
            readOutput(process);
            return process.waitFor();
        } catch (IOException | InterruptedException exception) {
            if (process != null) process.destroy();
            if (exception instanceof InterruptedException) Thread.currentThread().interrupt();
            return 1;
        }
    }

    private String readOutput(Process process) throws IOException {
        StringBuilder output = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (output.length() > 0) output.append('\n');
                output.append(line);
            }
        }
        return output.toString().trim();
    }

    @Override
    public void destroy() {
        System.exit(0);
    }
}
