package io.rungsmith.ignition.gitstudio.common;

import com.inductiveautomation.ignition.common.gson.Gson;
import com.inductiveautomation.ignition.common.gson.GsonBuilder;

/**
 * Shared Gson serializer using Ignition's bundled Gson so no extra JSON library is needed.
 */
public final class GitJson {
    private static final Gson GSON = new GsonBuilder()
        .disableHtmlEscaping()
        .create();

    private GitJson() {
    }

    public static Gson gson() {
        return GSON;
    }

    public static String toJson(Object value) {
        return GSON.toJson(value);
    }

    public static <T> T fromJson(String json, Class<T> type) {
        if (json == null || json.isBlank()) {
            return null;
        }
        return GSON.fromJson(json, type);
    }
}
