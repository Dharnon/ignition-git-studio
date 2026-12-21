package io.rungsmith.ignition.gitstudio.gateway.engine;

import java.util.List;

public final class MergeConflictException extends Exception {
    private final List<String> conflictedPaths;

    public MergeConflictException(List<String> conflictedPaths) {
        super("Merge conflicts in " + conflictedPaths.size() + " file(s)");
        this.conflictedPaths = List.copyOf(conflictedPaths);
    }

    public List<String> conflictedPaths() {
        return conflictedPaths;
    }
}
