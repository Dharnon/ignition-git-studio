package io.rungsmith.ignition.gitstudio.common;

public final class Constants {
    public static final String MODULE_ID = "io.rungsmith.ignition.gitstudio";
    public static final String MODULE_NAME = "Ignition Git Studio";
    public static final String MOUNT_ALIAS = "git-studio";
    public static final String RPC_PACKAGE_ID = "rungsmith-git-studio";
    public static final String PUSH_EVENT_REPO_CHANGED = "git-repo-changed";
    public static final String WORKTREES_DIR_NAME = "git-worktrees";
    public static final String GATEWAY_DATA_REPO_ID = "gateway-data";
    public static final String PROJECT_REPO_PREFIX = "project:";
    public static final String WEB_UI_BUNDLE_PATH = "/res/" + MOUNT_ALIAS + "/gitStudio.js";
    public static final String WEB_UI_COMPONENT_NAME = "GitStudioApp";
    public static final String API_BASE_PATH = "/data/" + MOUNT_ALIAS + "/api";

    private Constants() {
    }
}
