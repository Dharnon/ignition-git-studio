package io.rungsmith.ignition.gitstudio.gateway.security;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.inductiveautomation.ignition.common.gson.*;
import com.inductiveautomation.ignition.gateway.model.GatewayContext;
import com.inductiveautomation.ignition.gateway.secrets.Plaintext;

import io.rungsmith.ignition.gitstudio.common.GitJson;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.SshKeyInfo;
import io.rungsmith.ignition.gitstudio.gateway.engine.GitEngine.RemoteAuth;

import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;
import java.nio.file.*;
import java.util.*;

public final class CredentialStore {
    public static final String FILE = "git-studio-credentials.json";
    private final GatewayContext context;
    private final Path file, sshFile;
    // Context-free tests keep HTTPS credentials in memory.
    private final Map<String, RemoteAuth> memory = new HashMap<>();

    public CredentialStore(GatewayContext context, Path localDir) {
        this.context = context;
        file = localDir.resolve(FILE);
        sshFile = localDir.resolve("git-studio-ssh.json");
    }

    private JsonObject read(Path file) throws Exception {
        if (Files.isSymbolicLink(file) || Files.isSymbolicLink(file.getParent()))
            throw new IllegalStateException("Unsafe credential store");
        return Files.exists(file)
                ? GitJson.fromJson(Files.readString(file), JsonObject.class)
                : new JsonObject();
    }

    private void save(Path file, JsonObject data) throws Exception {
        Files.createDirectories(file.getParent());
        Path tmp = Files.createTempFile(file.getParent(), file.getFileName().toString(), ".tmp");
        try {
            Files.writeString(tmp, GitJson.toJson(data));
            Files.move(
                    tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    public synchronized void put(String repo, String remote, RemoteAuth auth) throws Exception {
        String key = repo + ":" + remote;
        if (auth == null || !auth.hasCredentials()) {
            removeToken(repo, remote);
            return;
        }
        if (context == null) {
            memory.put(key, auth);
            return;
        }
        var data = read(file);
        var entry = new JsonObject();
        entry.addProperty("username", Objects.requireNonNullElse(auth.username(), "git"));
        try (var plain = Plaintext.fromString(auth.token())) {
            entry.add("encryptedToken", context.getSystemEncryptionService().encryptToJson(plain));
        }
        data.add(key, entry);
        save(file, data);
    }

    public synchronized String username(String repo, String remote) throws Exception {
        String key = repo + ":" + remote;
        if (context == null)
            return memory.containsKey(key)
                    ? Objects.requireNonNullElse(memory.get(key).username(), "git")
                    : null;
        var data = read(file);
        return data.has(key) ? data.getAsJsonObject(key).get("username").getAsString() : null;
    }

    public synchronized RemoteAuth get(String repo, String remote) throws Exception {
        String key = repo + ":" + remote;
        if (context == null) return memory.get(key);
        var entry = read(file).getAsJsonObject(key);
        if (entry == null) return null;
        try (var plain =
                context.getSystemEncryptionService().decryptFromJson(entry.get("encryptedToken"))) {
            return new RemoteAuth(entry.get("username").getAsString(), plain.getAsString());
        }
    }

    private void removeToken(String repo, String remote) throws Exception {
        String key = repo + ":" + remote;
        if (context == null) {
            memory.remove(key);
            return;
        }
        var data = read(file);
        if (data.remove(key) != null) save(file, data);
    }

    public synchronized void remove(String repo, String remote) throws Exception {
        removeToken(repo, remote);
        setRemoteSshKey(repo, remote, null);
    }

    // Only tests run without a GatewayContext. Never persist their encryption key.
    private static final class Local {
        static final SecretKey KEY;
        static {
            try {
                KEY = KeyGenerator.getInstance("AES").generateKey();
            } catch (java.security.GeneralSecurityException ex) {
                throw new ExceptionInInitializerError(ex);
            }
        }
    }

    private JsonElement encrypt(String value) throws Exception {
        if (context != null) {
            try (var plain = Plaintext.fromString(value)) {
                return context.getSystemEncryptionService().encryptToJson(plain);
            }
        }
        var cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, Local.KEY);
        var encoder = Base64.getEncoder();
        return new JsonPrimitive(encoder.encodeToString(cipher.getIV()) + "."
                + encoder.encodeToString(cipher.doFinal(value.getBytes(UTF_8))));
    }

    private String decrypt(JsonElement value) throws Exception {
        if (context != null) {
            try (var plain = context.getSystemEncryptionService().decryptFromJson(value)) {
                return plain.getAsString();
            }
        }
        var parts = value.getAsString().split("\\.", 2);
        var decoder = Base64.getDecoder();
        var cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, Local.KEY, new GCMParameterSpec(128, decoder.decode(parts[0])));
        return new String(cipher.doFinal(decoder.decode(parts[1])), UTF_8);
    }

    private JsonObject ssh() throws Exception {
        var data = read(sshFile);
        if (!data.has("keys")) data.add("keys", new JsonObject());
        if (!data.has("remotes")) data.add("remotes", new JsonObject());
        return data;
    }

    private static void validateLabel(String label) {
        if (label == null || label.isBlank() || label.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("Invalid SSH key label");
    }

    public SshKeyInfo generateSshKey(String label, String passphrase) throws Exception {
        validateLabel(label);
        return importSshKey(label, SshKeys.generate(label, passphrase), passphrase);
    }

    public synchronized SshKeyInfo importSshKey(String label, String privateKeyPem, String passphrase)
            throws Exception {
        validateLabel(label);
        String pem = privateKeyPem.strip() + "\n";
        var info = SshKeys.info(label, pem, passphrase);
        var data = ssh();
        var entry = new JsonObject();
        entry.add("info", GitJson.gson().toJsonTree(info));
        entry.add("privateKey", encrypt(pem));
        if (info.hasPassphrase()) entry.add("passphrase", encrypt(passphrase));
        data.getAsJsonObject("keys").add(info.id(), entry);
        save(sshFile, data);
        return info;
    }

    public synchronized List<SshKeyInfo> listSshKeys() throws Exception {
        return ssh().getAsJsonObject("keys").entrySet().stream()
                .map(item -> GitJson.gson().fromJson(
                        item.getValue().getAsJsonObject().get("info"), SshKeyInfo.class))
                .toList();
    }

    public synchronized void deleteSshKey(String id) throws Exception {
        var data = ssh();
        if (data.getAsJsonObject("keys").remove(id) == null)
            throw new IllegalArgumentException("Unknown SSH key");
        data.getAsJsonObject("remotes").entrySet().removeIf(e -> id.equals(e.getValue().getAsString()));
        save(sshFile, data);
    }

    public synchronized void setRemoteSshKey(String repo, String remote, String sshKeyId)
            throws Exception {
        var data = ssh();
        var remotes = data.getAsJsonObject("remotes");
        var key = repo + ":" + remote;
        if (sshKeyId == null) {
            if (remotes.remove(key) == null) return;
        } else {
            if (!data.getAsJsonObject("keys").has(sshKeyId))
                throw new IllegalArgumentException("Unknown SSH key");
            remotes.addProperty(key, sshKeyId);
        }
        save(sshFile, data);
    }

    public synchronized boolean hasSshKey(String repo, String remote) throws Exception {
        return ssh().getAsJsonObject("remotes").has(repo + ":" + remote);
    }

    public synchronized RemoteAuth getSshAuth(String repo, String remote) throws Exception {
        var data = ssh();
        var id = data.getAsJsonObject("remotes").get(repo + ":" + remote);
        if (id == null) return null;
        var entry = data.getAsJsonObject("keys").getAsJsonObject(id.getAsString());
        var hosts = sshFile.resolveSibling("known_hosts").toAbsolutePath();
        if (Files.isSymbolicLink(hosts)) throw new IllegalStateException("Unsafe known_hosts");
        return new RemoteAuth(null, null, decrypt(entry.get("privateKey")),
                entry.has("passphrase") ? decrypt(entry.get("passphrase")) : null, hosts);
    }
}
