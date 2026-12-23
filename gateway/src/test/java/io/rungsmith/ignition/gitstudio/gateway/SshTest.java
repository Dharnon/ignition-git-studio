package io.rungsmith.ignition.gitstudio.gateway;

import static org.junit.jupiter.api.Assertions.*;

import io.rungsmith.ignition.gitstudio.common.GitJson;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.*;
import io.rungsmith.ignition.gitstudio.gateway.engine.*;
import io.rungsmith.ignition.gitstudio.gateway.security.*;
import io.rungsmith.ignition.gitstudio.gateway.service.*;

import org.apache.sshd.common.config.keys.PublicKeyEntry;
import org.apache.sshd.server.SshServer;
import org.apache.sshd.server.command.AbstractCommandSupport;
import org.apache.sshd.server.keyprovider.SimpleGeneratorHostKeyProvider;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.transport.UploadPack;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.nio.file.*;
import java.util.*;

@ResourceLock(Resources.SYSTEM_PROPERTIES)
class SshTest {
    @TempDir Path repo;
    private static final String PASSWORD = "test ssh 'password' $!";
    private final String id = "gateway-data";

    @AfterEach
    void clearProps() {
        System.clearProperty("gitstudio.allowPrivateRemotes");
    }

    @Test
    void lifecycle() throws Exception {
        var local = repo.resolve("local");
        var store = new CredentialStore(null, local);
        var engine = new JGitEmbeddedEngine();
        var service = new GitStudioService(repo, engine, store, new IgnitionSafetyGuard(null));
        String generated = service.dispatch("ssh.generate",
                GitJson.toJson(Map.of("label", "demo", "passphrase", PASSWORD)));
        var info = GitJson.fromJson(generated, SshKeyInfo.class);
        assertNotNull(info.id(), generated);
        assertTrue(info.publicKey().startsWith("ssh-ed25519 "));
        assertTrue(info.hasPassphrase());
        assertTrue(info.fingerprint().startsWith("SHA256:"));
        engine.initRepo(repo, "main");
        var fields = new HashMap<>(Map.of("repoId", id, "url", "git@github.com:org/demo.git", "sshKeyId", "missing"));
        assertFalse(GitJson.fromJson(service.dispatch("remote.add", GitJson.toJson(fields)), ActionResponse.class).ok());
        assertTrue(engine.listRemotes(repo).isEmpty());
        fields.put("sshKeyId", info.id());
        assertTrue(GitJson.fromJson(service.dispatch("remote.add", GitJson.toJson(fields)), ActionResponse.class).ok());
        var auth = new CredentialStore(null, local).getSshAuth(id, "origin");
        assertNotNull(auth);
        assertTrue(auth.hasSshKey());
        assertTrue(auth.sshPrivateKeyPem().startsWith("-----BEGIN OPENSSH PRIVATE KEY-----"));
        assertThrows(IllegalArgumentException.class, () -> SshKeys.parse(auth.sshPrivateKeyPem(), "wrong"));
        var imported = service.dispatch("ssh.import", GitJson.toJson(Map.of(
                "label", "copy", "privateKey", auth.sshPrivateKeyPem(), "passphrase", PASSWORD)));
        assertEquals(info.fingerprint(), GitJson.fromJson(imported, SshKeyInfo.class).fingerprint());
        var list = service.dispatch("ssh.list", "{}");
        assertEquals(2, GitJson.fromJson(list, SshKeyInfo[].class).length);
        for (String value : List.of(generated, imported, list, auth.toString(),
                Files.readString(local.resolve("git-studio-ssh.json")))) {
            assertFalse(value.contains(PASSWORD));
            assertFalse(value.contains("PRIVATE KEY"));
            assertFalse(value.contains(auth.sshPrivateKeyPem().lines().skip(1).findFirst().orElseThrow()));
        }
        if (Files.isExecutable(Path.of("/usr/bin/ssh-keygen"))) {
            var path = Files.createTempFile(repo, "identity", ".key");
            Files.writeString(path, auth.sshPrivateKeyPem());
            var child = new ProcessBuilder("ssh-keygen", "-lf", path.toString()).start();
            var output = new String(child.getInputStream().readAllBytes());
            assertEquals(0, child.waitFor());
            assertTrue(output.contains(info.fingerprint()));
        }
        var result = service.dispatch("ssh.delete", GitJson.toJson(Map.of("id", info.id())));
        assertTrue(GitJson.fromJson(result, ActionResponse.class).ok());
        assertNull(store.getSshAuth(id, "origin"));
        assertEquals(1, store.listSshKeys().size());
        var noPassword = store.generateSshKey("deploy", null);
        assertFalse(noPassword.hasPassphrase());
    }

    @ParameterizedTest
    @MethodSource("io.rungsmith.ignition.gitstudio.gateway.EngineTest#engines")
    void fetchWithManagedIdentityAndStrictKnownHosts(GitEngine engine) throws Exception {
        System.setProperty("gitstudio.allowPrivateRemotes", "true");
        var store = new CredentialStore(null, repo.resolve("module local"));
        var info = store.generateSshKey("deploy", PASSWORD);
        store.setRemoteSshKey(id, "origin", info.id());
        var auth = store.getSshAuth(id, "origin");
        Path source = repo.resolve("source"), client = repo.resolve("client");
        engine.initRepo(source, "main");
        Files.writeString(source.resolve("project.json"), "{\"title\":\"Demo\"}");
        engine.stage(source, List.of("project.json"));
        String sha = engine.commit(source, "init", false, null, null);
        engine.initRepo(client, "main");
        var keyProvider = new SimpleGeneratorHostKeyProvider();
        var serverKey = keyProvider.loadKeys(null).iterator().next();
        try (var server = SshServer.setUpDefaultServer()) {
            server.setHost("127.0.0.1");
            server.setPort(0);
            server.setKeyPairProvider(keyProvider);
            server.setPublickeyAuthenticator((user, key, session) -> user.equals("git")
                    && info.publicKey().equals(PublicKeyEntry.toString(key) + " deploy"));
            server.setCommandFactory((channel, command) -> new AbstractCommandSupport(command, null) {
                public void run() {
                    try (var git = Git.open(source.toFile());
                            var upload = new UploadPack(git.getRepository())) {
                        upload.upload(getInputStream(), getOutputStream(), getErrorStream());
                        onExit(0);
                    } catch (Exception ex) {
                        onExit(1);
                    }
                }
            });
            server.start();
            engine.addRemote(client, "origin", "ssh://git@127.0.0.1:" + server.getPort() + "/test.git");
            var service = new GitStudioService(client, engine, store, new IgnitionSafetyGuard(null));

            // StrictHostKeyChecking=yes must reject unpinned host!
            var unpinned = GitJson.fromJson(
                    service.dispatch("remote.fetch", GitJson.toJson(Map.of("repoId", id))), ActionResponse.class);
            assertFalse(unpinned.ok(), "Unpinned SSH host must be rejected");

            // Pin host key via CredentialStore
            String[] parts = PublicKeyEntry.toString(serverKey.getPublic()).split("\\s+");
            String hostSpec = "[127.0.0.1]:" + server.getPort();
            var entry = store.addKnownHost(hostSpec, parts[0], parts[1]);
            assertEquals(hostSpec, entry.host());
            assertTrue(entry.fingerprint().startsWith("SHA256:"));

            var fetch = GitJson.fromJson(
                    service.dispatch("remote.fetch", GitJson.toJson(Map.of("repoId", id))), ActionResponse.class);
            assertTrue(fetch.ok(), fetch.message());
            assertEquals("Fetched", engine.fetch(client, "origin", auth));

            // Mutate pinned host key -> must fail!
            var other = new SimpleGeneratorHostKeyProvider().loadKeys(null).iterator().next();
            String changed = hostSpec + " " + PublicKeyEntry.toString(other.getPublic()) + "\n";
            Files.writeString(auth.knownHostsPath(), changed);
            assertThrows(Exception.class, () -> engine.fetch(client, "origin", auth));
            assertEquals(changed, Files.readString(auth.knownHostsPath()));
            assertTrue(engine.getBranches(client).stream().anyMatch(b -> b.remote() && b.sha().equals(sha)));
        }
    }
}
