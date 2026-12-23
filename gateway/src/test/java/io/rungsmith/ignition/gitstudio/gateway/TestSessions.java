package io.rungsmith.ignition.gitstudio.gateway;

import com.inductiveautomation.ignition.common.model.ApplicationScope;
import com.inductiveautomation.ignition.common.rpc.PushNotificationSerializer;
import com.inductiveautomation.ignition.common.rpc.RpcCall;
import com.inductiveautomation.ignition.gateway.clientcomm.ClientReqSession;
import com.inductiveautomation.ignition.gateway.clientcomm.MutabilityMode;

import jakarta.servlet.ServletContext;

import java.util.*;
import java.util.function.Predicate;

final class TestSessions {
    private TestSessions() {}

    static ClientReqSession designer(String username, String projectName, String remoteAddr, boolean valid) {
        return create(username, projectName, remoteAddr, valid, ApplicationScope.DESIGNER, null);
    }

    static ClientReqSession withUser(
            String username, Object userObj, String projectName, String remoteAddr, boolean valid, int scope) {
        return create(username, projectName, remoteAddr, valid, scope, userObj);
    }

    private static ClientReqSession create(
            String username, String projectName, String remoteAddr, boolean valid, int scope, Object userObj) {
        Map<String, Object> attrs = new HashMap<>();
        if (username != null) attrs.put(ClientReqSession.SESSION_USERNAME, username);
        if (projectName != null) attrs.put(ClientReqSession.SESSION_PROJECT_NAME, projectName);
        if (remoteAddr != null) attrs.put(ClientReqSession.SESSION_REMOTE_ADDR, remoteAddr);
        if (userObj != null) attrs.put(ClientReqSession.SESSION_USER, userObj);
        return new ClientReqSession() {
            @Override public Locale getLocale() { return Locale.ROOT; }
            @Override public <T> void addNotification(String a, String b, T c, PushNotificationSerializer<T> d) {}
            @Override public void addNotification(String a, String b) {}
            @Override public int getScope() { return scope; }
            @Override public boolean isDesigner() { return scope == ApplicationScope.DESIGNER; }
            @Override public String getPublicId() { return "test-session"; }
            @Override public void addRpcFilter(String id, Predicate<RpcCall> filter) {}
            @Override public void removeRpcFilter(String id) {}
            @Override public boolean isValid() { return valid; }
            @Override public MutabilityMode getMutabilityMode() { return null; }
            @Override public long getCreationTime() { return 0; }
            @Override public String getId() { return "test-session"; }
            @Override public long getLastAccessedTime() { return 0; }
            @Override public ServletContext getServletContext() { return null; }
            @Override public void setMaxInactiveInterval(int interval) {}
            @Override public int getMaxInactiveInterval() { return 0; }
            @Override public Object getAttribute(String name) { return attrs.get(name); }
            @Override public Enumeration<String> getAttributeNames() { return Collections.enumeration(attrs.keySet()); }
            @Override public void setAttribute(String name, Object value) { attrs.put(name, value); }
            @Override public void removeAttribute(String name) { attrs.remove(name); }
            @Override public void invalidate() {}
            @Override public boolean isNew() { return false; }
        };
    }
}
