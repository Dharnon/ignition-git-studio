# Third-Party Licenses

Ignition Git Studio is licensed under the Apache License, Version 2.0 (see [LICENSE](LICENSE) and [NOTICE](NOTICE)).

The following third-party software components are bundled in the module artifact or provided by the host Ignition 8.3 runtime.

## Bundled Runtime Dependencies (`.modl`)

| Component | Coordinate / Artifact | Version | License | Notes |
| --- | --- | --- | --- | --- |
| Eclipse JGit | `org.eclipse.jgit:org.eclipse.jgit` | `7.1.0.202411261347-r` | EDL-1.0 (BSD 3-Clause) | Pure-Java Git engine embedded in Gateway scope |
| Eclipse JGit Apache MINA SSHD Transport | `org.eclipse.jgit:org.eclipse.jgit.ssh.apache` | `7.1.0.202411261347-r` | EDL-1.0 (BSD 3-Clause) | SSH transport adapter for JGit |
| Apache MINA SSHD (OSGi & SFTP) | `org.apache.sshd:sshd-osgi`, `org.apache.sshd:sshd-sftp` | `2.14.0` | Apache-2.0 | Transitive dependency of `org.eclipse.jgit.ssh.apache` |
| JavaEWAH | `com.googlecode.javaewah:JavaEWAH` | `1.2.3` | Apache-2.0 | Transitive dependency of `org.eclipse.jgit` |
| EdDSA-Java | `net.i2p.crypto:eddsa` | `0.3.0` | CC0-1.0 | Transitive dependency for Ed25519 SSH support |
| java-diff-utils | `io.github.java-diff-utils:java-diff-utils` | `4.18` | Apache-2.0 | Unified and inline diff calculation |

## Bundled Web UI Dependencies (`web-ui` / `mounted/gitStudio.js`)

| Component | Package | Version | License | Notes |
| --- | --- | --- | --- | --- |
| Phosphor Icons React | `@phosphor-icons/react` | `^2.1.10` | MIT | UI iconography bundled into Gateway WebUI |

## Provided by Ignition 8.3 Runtime (Not Bundled)

| Component | Coordinate / Package | Version | License | Notes |
| --- | --- | --- | --- | --- |
| React | `react` | `18.2.0` | MIT | Provided by Ignition Gateway at runtime in UMD / SystemJS mode |
| ReactDOM | `react-dom` | `18.2.0` | MIT | Provided by Ignition Gateway at runtime in UMD / SystemJS mode |
| Ignition SDK | `com.inductiveautomation.ignitionsdk:*` | `8.3.11` | Inductive Automation SDK License | `compileOnly`; runtime jars (including `slf4j-api`, `gson`, `bcprov`) are excluded from the `.modl` |

## Test-Only Dependencies (Not Bundled)

| Component | Coordinate | Version | License |
| --- | --- | --- | --- |
| JUnit Jupiter | `org.junit.jupiter:junit-jupiter` | `5.11.4` | EPL-2.0 |
