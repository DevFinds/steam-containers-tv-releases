package com.limelight.nvstream.http;

import java.util.List;

public final class CouchProfile {
    public static final String NAME = "Steam Containers";

    private CouchProfile() {}

    public static NvApp find(List<NvApp> apps) {
        NvApp match = null;
        for (NvApp app : apps) {
            if (NAME.equals(app.getAppName())) {
                if (match != null || app.getAppId() <= 0) return null;
                match = app;
            }
        }
        if (match != null) {
            for (NvApp app : apps) {
                if (app != match && app.getAppId() == match.getAppId()) return null;
            }
        }
        return match;
    }

    public enum Action { MISSING, BUSY, CONFIRM, START, CANCEL }

    public static Action decide(NvApp app, int running, int saved, boolean automatic) {
        if (app == null) return Action.MISSING;
        if (running != 0 && running != app.getAppId()) return Action.BUSY;
        if (saved == app.getAppId()) return Action.START;
        return automatic ? Action.CANCEL : Action.CONFIRM;
    }
}
