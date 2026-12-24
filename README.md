# Ignition Git Studio

**Review what changed in a Perspective view before it reaches your live Gateway.**

A Git workbench that runs inside Ignition 8.3, in both the Gateway web UI and the Designer. Engineers and AI coding agents work on separate branches. A person reviews the result and decides what goes live.

[![Release v0.5.0](https://img.shields.io/badge/release-v0.5.0-2f855a)](https://github.com/Dharnon/ignition-git-studio/releases/tag/v0.5.0)
[![Ignition 8.3+](https://img.shields.io/badge/Ignition-8.3%2B-308cda)](https://inductiveautomation.com/ignition/)
[![License: Apache-2.0](https://img.shields.io/badge/License-Apache--2.0-blue.svg)](./LICENSE)

![Before and after render of a Perspective view inside an Ignition 8.3.6 Gateway](./docs/screenshots/gateway-visual-sidebyside.png)

**[Download the latest release](https://github.com/Dharnon/ignition-git-studio/releases/latest)** · [Install](#quickstart) · [Connect an AI agent](./docs/reference.md#ai-agent-integration-mcp-server-skill--rest-api) · [Reference](./docs/reference.md)

## Why

A `view.json` diff tells you that 196 lines changed. It does not tell you what the operator will see. Git Studio renders the view before and after the change, so the reviewer can compare both screens.

## What you can do

### See the difference on screen

Compare side by side, drag a slider, or highlight the changed pixels. Desktop and mobile viewports. The renders come from the [preview runner](./docs/reference.md#visual-perspective-preview-runner); without them you get a structural wireframe.

![Changed pixels highlighted in the Gateway web UI](./docs/screenshots/gateway-visual-diff.png)

### Give each agent its own branch

Each agent claims an isolated Git worktree and commits there. Agents cannot approve or promote through the MCP server or CLI. A reviewer approves an exact commit, and promotion creates a backup ref first.

![Designer workbench with a semantic diff of an agent branch](./docs/screenshots/designer-workbench-dark.png)

### Resolve conflicts in the Designer

Ours, theirs and an editable result, with JSON validation and a secret scan.

![Three pane conflict resolver with sample data](./docs/screenshots/designer-conflict-resolver-dark.png)

## Requirements

Ignition 8.3.11 or later is recommended. The module declares 8.3.0 as its minimum and logs a warning on versions older than 8.3.11 (CVE-2026-114938).

## Quickstart

### 1. Browser-Only Interactive Preview (No Ignition Required)

Download `ignition-git-studio-v0.5.0-bundle.zip` from [GitHub Releases](https://github.com/Dharnon/ignition-git-studio/releases/tag/v0.5.0), extract it, and open `preview/index.html` in any browser — or build it from source:

```bash
cd web-ui && npm ci && npm run build:standalone
# Open web-ui/dist-standalone/index.html
```

### 2. Disposable Docker Gateway (Ignition 8.3.11+, Signed `.modl`)

The release `IgnitionGitStudio.modl` is signed with the RungSmith code-signing certificate — **no `-Dignition.allowunsignedmodules=true` flag is required**.

```bash
mkdir -p ./modules ./git-worktrees
# Place IgnitionGitStudio.modl (from GitHub Releases or build/) into ./modules/

docker run -d --name ignition-git-studio \
  -p 9088:8088 \
  -e ACCEPT_IGNITION_EULA=Y \
  -e GATEWAY_ADMIN_USERNAME=admin \
  -e GATEWAY_ADMIN_PASSWORD=change-me-now \
  -e IGNITION_EDITION=standard \
  -v "$(pwd)/modules/IgnitionGitStudio.modl:/usr/local/bin/ignition/user-lib/modules/IgnitionGitStudio.modl:ro" \
  -v "$(pwd)/git-worktrees:/git-worktrees" \
  inductiveautomation/ignition:8.3.11
```

Open `http://127.0.0.1:9088/app/platform/git-studio` after commissioning and trust the **RungSmith Ignition Git Studio** certificate once under **Platform → System → Modules** when prompted.

> **Important Docker note:** Do **not** set `GATEWAY_MODULES_ENABLED` to a restricted list (such as `perspective,sfc`) when mounting third-party `.modl` files directly into `user-lib/modules/`. Ignition 8.3 disables any module omitted from that list.

### 3. Install on an Existing Ignition 8.3 Gateway

1. Download `IgnitionGitStudio.modl` and verify its SHA-256 against `SHA256SUMS.txt` from [Releases](https://github.com/Dharnon/ignition-git-studio/releases/tag/v0.5.0).
2. Navigate to **Platform → System → Modules → Install or Upgrade a Module**.
3. Upload `IgnitionGitStudio.modl` and accept the certificate prompt (`RungSmith Ignition Git Studio`).
4. Open **Platform → Git Studio** in the Gateway WebUI, or open the **Git Studio** dock panel inside the Ignition Designer.

## Building, Testing & Code Signing

Requirements: **JDK 17+**, **Node.js 22+**, and **npm**.

```bash
# Typecheck and build Gateway & standalone WebUI bundles
cd web-ui && npm ci && npm run typecheck && npm run build && npm run build:standalone && cd ..

# Run all Java unit/UI tests (:common, :gateway, :designer) and package .modl
./gradlew clean test build

# Run MCP, CLI, and png-diff tests
node --test tools/git-studio-clients.test.mjs
```

Current automated suite: **163/163 passing** (`:common` 22, `:gateway` 48, `:designer` 88, Node 5).

### Generating a Self-Signed Certificate & Signing `.modl`

Credentials are always written **outside** the repository (default `$HOME/.config/ignition-git-studio/signing`, `0700`/`0600` permissions):

```bash
./scripts/generate-signing-cert.sh --out-dir "$HOME/.config/ignition-git-studio/signing"
source "$HOME/.config/ignition-git-studio/signing/signing.env"
./gradlew clean test build -PsignModl=true
```

Signed artifact output: `build/IgnitionGitStudio.modl` (unsigned build is emitted alongside as `build/IgnitionGitStudio.unsigned.modl`). To sign with a commercial CA code-signing certificate, pass the same Gradle properties or `IGNITION_SIGNING_*` env vars:

```bash
./gradlew clean test build -PsignModl=true \
  -Pignition.signing.keystoreFile=/path/to/keystore.p12 \
  -Pignition.signing.keystorePassword=... \
  -Pignition.signing.certFile=/path/to/cert.p7b \
  -Pignition.signing.certAlias=... \
  -Pignition.signing.certPassword=...
```

---

## Compatibility & Current Status

- **Ignition runtime:** Built against SDK `8.3.11` (`requiredIgnitionVersion` `8.3.0`). **8.3.11+** is strongly recommended for production due to CVE-2026-114938; older Gateways log a startup warning.
- **Verified end-to-end:** Linux host + Docker `inductiveautomation/ignition:8.3.6` (signed `.modl` loaded without `-Dignition.allowunsignedmodules=true`, real Perspective Chromium renders, API/RBAC/audit checks, Designer headless Swing UI snapshot suite).
- **Pending external items:**
  - **Windows Gateway QA:** Not yet executed on a Windows Ignition Gateway host.
  - **CA Code-Signing Certificate:** Current release `.modl` is signed with a self-signed RungSmith RSA-3072 certificate (5-year validity, trusted once on install) until a commercial CA certificate is configured.
  - **GitHub Actions CI:** Ready at [`docs/ci.workflow.yml`](./docs/ci.workflow.yml) (needs to be moved to `.github/workflows/ci.yml` from a session with GitHub `workflow` scope).

---

## License

Licensed under the **Apache License, Version 2.0**. See [LICENSE](./LICENSE), [NOTICE](./NOTICE), and [THIRD-PARTY-LICENSES.md](./THIRD-PARTY-LICENSES.md).
