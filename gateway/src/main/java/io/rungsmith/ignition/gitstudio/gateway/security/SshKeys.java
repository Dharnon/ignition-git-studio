package io.rungsmith.ignition.gitstudio.gateway.security;

import static java.nio.charset.StandardCharsets.UTF_8;

import io.rungsmith.ignition.gitstudio.common.model.GitModels.SshKeyInfo;

import org.apache.sshd.common.NamedResource;
import org.apache.sshd.common.config.keys.*;
import org.apache.sshd.common.config.keys.writer.openssh.*;
import org.apache.sshd.common.digest.BuiltinDigests;
import org.apache.sshd.common.util.security.SecurityUtils;
import org.apache.sshd.common.util.security.eddsa.EdDSASecurityProviderUtils;

import java.io.*;
import java.security.*;
import java.security.interfaces.EdECPrivateKey;
import java.time.Instant;
import java.util.*;

public final class SshKeys {
    private SshKeys() {}

    static String generate(String label, String password) throws Exception {
        // SSHD 2.14's OpenSSH codec expects its EdDSA provider's key classes.
        var generated = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        byte[] seed = ((EdECPrivateKey) generated.getPrivate()).getBytes().orElseThrow();
        try {
            var key = EdDSASecurityProviderUtils.generateEDDSAPrivateKey(seed);
            var pair = new KeyPair(EdDSASecurityProviderUtils.recoverEDDSAPublicKey(key), key);
            OpenSSHKeyEncryptionContext encryption = null;
            if (password != null && !password.isEmpty()) {
                encryption = new OpenSSHKeyEncryptionContext();
                encryption.setCipherType("256");
                encryption.setPassword(password);
            }
            var output = new ByteArrayOutputStream();
            OpenSSHKeyPairResourceWriter.INSTANCE.writePrivateKey(pair, label, encryption, output);
            return output.toString(UTF_8);
        } finally {
            Arrays.fill(seed, (byte) 0);
        }
    }

    public static KeyPair parse(String pem, String password) {
        try {
            var keys = SecurityUtils.loadKeyPairIdentities(null, NamedResource.ofName("identity"),
                    new ByteArrayInputStream(pem.getBytes(UTF_8)),
                    password == null ? FilePasswordProvider.EMPTY : FilePasswordProvider.of(password));
            var iterator = keys.iterator();
            var key = iterator.next();
            if (iterator.hasNext() || key.getPrivate() == null || key.getPublic() == null)
                throw new IllegalArgumentException();
            return key;
        } catch (Exception ex) {
            throw new IllegalArgumentException("Invalid SSH key or passphrase");
        }
    }

    static SshKeyInfo info(String label, String pem, String password) {
        var key = parse(pem, password).getPublic();
        return new SshKeyInfo(UUID.randomUUID().toString(), label, KeyUtils.getKeyType(key),
                KeyUtils.getFingerPrint(BuiltinDigests.sha256, key),
                PublicKeyEntry.toString(key) + " " + label, password != null && !password.isEmpty(),
                Instant.now().getEpochSecond());
    }
}
