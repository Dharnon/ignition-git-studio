package io.rungsmith.ignition.gitstudio.gateway.engine;

import io.rungsmith.ignition.gitstudio.gateway.security.SshKeys;

import org.eclipse.jgit.transport.SshConfigStore;
import org.eclipse.jgit.transport.sshd.*;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/** Isolate module-managed identities and host trust from the Gateway service account. */
final class StudioSshConfig implements SshConfigStore, SshConfigStore.HostConfig {
    static SshdSessionFactory factory(GitEngine.RemoteAuth auth) throws IOException {
        var key = SshKeys.parse(auth.sshPrivateKeyPem(), auth.sshPassphrase());
        var hosts = auth.knownHostsPath().toAbsolutePath();
        Files.createDirectories(hosts.getParent());
        try {
            Files.createFile(hosts);
        } catch (FileAlreadyExistsException exists) {
            if (!Files.isRegularFile(hosts, LinkOption.NOFOLLOW_LINKS)) throw exists;
        }
        var dir = hosts.getParent().toFile();
        return new SshdSessionFactoryBuilder()
                .setHomeDirectory(dir)
                .setSshDirectory(dir)
                .setConfigStoreFactory((home, config, user) -> new StudioSshConfig())
                .setDefaultKnownHostsFiles(ignored -> List.of(hosts))
                .setDefaultIdentities(ignored -> List.of())
                .setDefaultKeysProvider(ignored -> List.of(key))
                .setPreferredAuthentications("publickey")
                .setConnectorFactory(null)
                .build(null);
    }

    public HostConfig lookup(String host, int port, String user) { return this; }
    public HostConfig lookupDefault(String host, int port, String user) { return this; }
    public Map<String, String> getOptions() { return Map.of("StrictHostKeyChecking", "accept-new"); }
    public Map<String, List<String>> getMultiValuedOptions() { return Map.of(); }
    public String getValue(String name) { return getOptions().get(name); }
    public List<String> getValues(String name) { return List.of(); }
}
