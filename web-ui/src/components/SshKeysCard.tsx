import React, { useEffect, useState } from "react";
import { gitApi } from "../api/gitApi";
import { ActionResponse, KnownHostEntry, SshKeyInfo } from "../types/git";
import { copyToClipboard, formatAbsoluteTime, formatRelativeTime } from "../utils/format";
import { IconCheck, IconCopy, IconImport, IconKey, IconLock, IconPlus, IconRefresh, IconShield, IconTrash } from "./Icons";
import { Select } from "./Select";
import { ActionRunner, ConfirmRequest, errMsg } from "./shared";

interface SshKeysCardProps {
  refreshToken: number;
  busy: boolean;
  onAction: ActionRunner;
  onConfirm: (req: ConfirmRequest) => void;
}

type FormMode = "none" | "generate" | "import";

/** Adapts key-returning endpoints to the generic mutation-runner contract. */
function keyToAction(k: SshKeyInfo, verb: string): ActionResponse {
  return {
    ok: true,
    message: `SSH key “${k.label}” ${verb}`,
    code: "OK",
    detail: k.fingerprint,
    rescanned: false,
    activeDesigners: null,
    blockedPaths: null,
  };
}

const PEM_RE = /-----BEGIN [A-Z ]*PRIVATE KEY-----[\s\S]+-----END [A-Z ]*PRIVATE KEY-----/;

/** Gateway-managed SSH keys: list, copy public key, generate Ed25519, import PEM, delete. */
export const SshKeysCard: React.FC<SshKeysCardProps> = ({ refreshToken, busy, onAction, onConfirm }) => {
  const [keys, setKeys] = useState<SshKeyInfo[] | null>(null);
  const [knownHosts, setKnownHosts] = useState<KnownHostEntry[] | null>(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [form, setForm] = useState<FormMode>("none");
  const [label, setLabel] = useState("");
  const [passphrase, setPassphrase] = useState("");
  const [privateKey, setPrivateKey] = useState("");
  const [touched, setTouched] = useState(false);
  const [copiedId, setCopiedId] = useState<string | null>(null);
  const [freshId, setFreshId] = useState<string | null>(null);

  const [hostFormOpen, setHostFormOpen] = useState(false);
  const [hostName, setHostName] = useState("");
  const [hostKeyType, setHostKeyType] = useState("ssh-ed25519");
  const [hostKeyBase64, setHostKeyBase64] = useState("");
  const [hostTouched, setHostTouched] = useState(false);

  useEffect(() => {
    let cancelled = false;
    setLoading(true);
    setError(null);
    gitApi
      .getSshKeys()
      .then((k) => !cancelled && setKeys(k))
      .catch((e) => !cancelled && setError(errMsg(e)))
      .finally(() => !cancelled && setLoading(false));
    gitApi
      .getKnownHosts()
      .then((h) => !cancelled && setKnownHosts(h))
      .catch(() => !cancelled && setKnownHosts([]));
    return () => {
      cancelled = true;
    };
  }, [refreshToken]);

  useEffect(() => {
    if (!copiedId) return;
    const t = window.setTimeout(() => setCopiedId(null), 1600);
    return () => window.clearTimeout(t);
  }, [copiedId]);

  const openForm = (m: FormMode) => {
    setForm((cur) => (cur === m ? "none" : m));
    setLabel("");
    setPassphrase("");
    setPrivateKey("");
    setTouched(false);
  };

  const labelError = !label.trim()
    ? "Label is required"
    : (keys || []).some((k) => k.label.toLowerCase() === label.trim().toLowerCase())
    ? "A key with this label already exists"
    : null;
  const pemError = form === "import" && !PEM_RE.test(privateKey.trim()) ? "Paste a PEM / OpenSSH private key (-----BEGIN … PRIVATE KEY-----)" : null;
  const formError = labelError || pemError;

  const submit = async () => {
    setTouched(true);
    if (formError || busy) return;
    const created: { id: string | null } = { id: null };
    const isGen = form === "generate";
    const ok = await onAction(
      isGen ? `Generate SSH key ${label.trim()}` : `Import SSH key ${label.trim()}`,
      async () => {
        const k = isGen
          ? await gitApi.generateSshKey(label.trim(), passphrase || undefined)
          : await gitApi.importSshKey(label.trim(), privateKey.trim(), passphrase || undefined);
        created.id = k.id;
        return keyToAction(k, isGen ? "generated" : "imported");
      }
    );
    if (ok) {
      setFreshId(created.id);
      openForm("none");
    }
  };

  const copyKey = (k: SshKeyInfo) =>
    copyToClipboard(k.publicKey).then((ok) => {
      if (ok) setCopiedId(k.id);
    });

  const doDelete = (k: SshKeyInfo) =>
    onConfirm({
      title: "Delete SSH key",
      message: (
        <>
          Delete <strong>{k.label}</strong> (<span>{k.fingerprint}</span>) from the Gateway? Remotes using
          it will fail to authenticate until another key is assigned. Remember to remove the public key from GitHub / GitLab
          as well.
        </>
      ),
      confirmLabel: "Delete key",
      tone: "danger",
      onConfirm: () => {
        onAction(`Delete SSH key ${k.label}`, () => gitApi.deleteSshKey(k.id), { successTitle: `SSH key “${k.label}” deleted` });
      },
    });

  const list = keys || [];
  const hostList = knownHosts || [];
  const hostFormError = !hostName.trim()
    ? "Host is required"
    : !hostKeyBase64.trim()
    ? "Base64 public key is required"
    : null;

  const submitKnownHost = async () => {
    setHostTouched(true);
    if (hostFormError || busy) return;
    const h = hostName.trim();
    const ok = await onAction(
      `Trust SSH host ${h}`,
      () => gitApi.addKnownHost(h, hostKeyType, hostKeyBase64.trim()),
      { successTitle: `Trusted SSH host ${h}` }
    );
    if (ok) {
      setHostName("");
      setHostKeyBase64("");
      setHostTouched(false);
      setHostFormOpen(false);
    }
  };

  const doRemoveKnownHost = (entry: KnownHostEntry) =>
    onConfirm({
      title: "Remove trusted SSH host",
      message: (
        <>
          Remove <strong>{entry.host}</strong> (<span>{entry.fingerprint}</span>) from trusted hosts?
          Strict host key checking will block connections to it until re-pinned.
        </>
      ),
      confirmLabel: "Remove host",
      tone: "danger",
      onConfirm: () => {
        onAction(`Remove host ${entry.host}`, () => gitApi.removeKnownHost(entry.host), {
          successTitle: `Removed trusted host ${entry.host}`,
        });
      },
    });

  return (
    <div style={{ display: "flex", flexDirection: "column", gap: 16 }}>
    <div className="igs-card">
      <div className="igs-card-header">
        <div>
          <h3 className="igs-card-title">
            <IconKey size={16} /> SSH keys
            <span className="igs-pill" style={{ height: 19 }}>
              {list.length}
            </span>
            {loading && <IconRefresh size={12} className="igs-spin" />}
          </h3>
          <div className="igs-card-subtitle">
            Private keys stay encrypted on the Gateway — only public keys and fingerprints reach the browser.
          </div>
        </div>
        <div style={{ display: "flex", gap: 6 }}>
          <button
            type="button"
            className={`igs-btn igs-btn-sm ${form === "import" ? "is-pressed" : ""}`}
            disabled={busy}
            onClick={() => openForm("import")}
            aria-expanded={form === "import"}
          >
            <IconImport size={12} /> Import key
          </button>
          <button
            type="button"
            className="igs-btn igs-btn-sm"
            disabled={busy}
            onClick={() => openForm("generate")}
            aria-expanded={form === "generate"}
          >
            <IconPlus size={12} /> Generate Ed25519 key
          </button>
        </div>
      </div>

      {form !== "none" && (
        <form
          className="igs-ssh-form"
          onSubmit={(e) => {
            e.preventDefault();
            submit();
          }}
          autoComplete="off"
        >
          <div className="igs-ssh-form-title">{form === "generate" ? "Generate a new Ed25519 key pair" : "Import an existing private key"}</div>
          <div className="igs-ssh-form-grid">
            <div className="igs-field">
              <label htmlFor="igs-ssh-label">Label</label>
              <input
                id="igs-ssh-label"
                className="igs-input"
                autoFocus
                placeholder={form === "generate" ? "Plant GitLab Ed25519" : "GitHub CI Key"}
                value={label}
                onChange={(e) => setLabel(e.target.value)}
              />
            </div>
            <div className="igs-field">
              <label htmlFor="igs-ssh-pass">Passphrase (optional)</label>
              <input
                id="igs-ssh-pass"
                className="igs-input"
                type="password"
                autoComplete="new-password"
                placeholder={form === "generate" ? "Encrypts the private key at rest" : "Only if the key is encrypted"}
                value={passphrase}
                onChange={(e) => setPassphrase(e.target.value)}
              />
            </div>
          </div>
          {form === "import" && (
            <div className="igs-field">
              <label htmlFor="igs-ssh-pem">Private key (PEM / OpenSSH)</label>
              <textarea
                id="igs-ssh-pem"
                className="igs-textarea igs-mono igs-ssh-pem"
                rows={6}
                spellCheck={false}
                placeholder={"-----BEGIN OPENSSH PRIVATE KEY-----\n…\n-----END OPENSSH PRIVATE KEY-----"}
                value={privateKey}
                onChange={(e) => setPrivateKey(e.target.value)}
              />
            </div>
          )}
          {touched && formError && (
            <span className="igs-field-hint" style={{ color: "var(--igs-danger)" }}>
              {formError}
            </span>
          )}
          <div className="igs-ssh-form-actions">
            <span className="igs-field-hint">
              {form === "generate"
                ? "After generating, copy the public key into your Git host's deploy keys (write access for push)."
                : "The private key is sent once over the admin session and never returned."}
            </span>
            <button type="button" className="igs-btn igs-btn-sm" onClick={() => openForm("none")} disabled={busy}>
              Cancel
            </button>
            <button type="submit" className="igs-btn igs-btn-primary igs-btn-sm" disabled={busy || (touched && !!formError)}>
              {form === "generate" ? (
                <>
                  <IconKey size={12} /> Generate
                </>
              ) : (
                <>
                  <IconImport size={12} /> Import
                </>
              )}
            </button>
          </div>
        </form>
      )}

      {error ? (
        <div className="igs-card-body" style={{ color: "var(--igs-danger)" }}>
          {error}
        </div>
      ) : list.length === 0 ? (
        <div className="igs-card-body" style={{ color: "var(--igs-text-dim)", textAlign: "center", padding: 22 }}>
          {loading ? "Loading SSH keys…" : "No Gateway-managed SSH keys. Generate one to push to git@ remotes without touching the service account."}
        </div>
      ) : (
        <table className="igs-list-table igs-ssh-table">
          <thead>
            <tr>
              <th>Label</th>
              <th>Algorithm</th>
              <th>Fingerprint</th>
              <th>Created</th>
              <th style={{ textAlign: "right" }}>Actions</th>
            </tr>
          </thead>
          <tbody>
            {list.map((k) => (
              <tr key={k.id} className={freshId === k.id ? "is-fresh" : undefined}>
                <td>
                  <span style={{ display: "inline-flex", alignItems: "center", gap: 6 }}>
                    <strong>{k.label}</strong>
                    {k.hasPassphrase && (
                      <span className="igs-ssh-lock" title="Protected by a passphrase">
                        <IconLock size={11} />
                      </span>
                    )}
                    {freshId === k.id && <span className="igs-pill igs-pill-accent" style={{ height: 18 }}>new</span>}
                  </span>
                  <div className="igs-truncate igs-ssh-pub" title={k.publicKey}>
                    {k.publicKey}
                  </div>
                </td>
                <td>
                  <span className="igs-pill" style={{ height: 20 }}>
                    {k.algorithm}
                  </span>
                </td>
                <td style={{ fontSize: 11.5, color: "var(--igs-text-muted)", wordBreak: "break-all" }}>
                  {k.fingerprint}
                </td>
                <td style={{ color: "var(--igs-text-dim)", fontSize: 11.5, whiteSpace: "nowrap" }} title={formatAbsoluteTime(k.createdEpochSeconds)}>
                  {formatRelativeTime(k.createdEpochSeconds)}
                </td>
                <td style={{ textAlign: "right", whiteSpace: "nowrap" }}>
                  <span style={{ display: "inline-flex", gap: 4 }}>
                    <button type="button" className="igs-btn igs-btn-sm" onClick={() => copyKey(k)} title="Copy the public key (paste it into GitHub / GitLab deploy keys)">
                      {copiedId === k.id ? (
                        <>
                          <IconCheck size={12} /> Copied
                        </>
                      ) : (
                        <>
                          <IconCopy size={12} /> Copy public key
                        </>
                      )}
                    </button>
                    <button
                      type="button"
                      className="igs-btn igs-btn-danger igs-btn-sm igs-btn-icon"
                      disabled={busy}
                      onClick={() => doDelete(k)}
                      aria-label={`Delete SSH key ${k.label}`}
                      title="Delete key"
                    >
                      <IconTrash size={12} />
                    </button>
                  </span>
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
    </div>

    <div className="igs-card">
      <div className="igs-card-header">
        <div>
          <h3 className="igs-card-title">
            <IconShield size={16} /> Trusted SSH hosts
            <span className="igs-pill" style={{ height: 19 }}>
              {hostList.length}
            </span>
          </h3>
          <div className="igs-card-subtitle">
            Strict host key checking is enforced. Pin remote server keys here before fetching or pushing over SSH.
          </div>
        </div>
        <button
          type="button"
          className="igs-btn igs-btn-sm"
          disabled={busy}
          onClick={() => {
            setHostFormOpen((open) => !open);
            setHostTouched(false);
          }}
          aria-expanded={hostFormOpen}
        >
          <IconPlus size={12} /> Add host key
        </button>
      </div>

      {hostFormOpen && (
        <form
          className="igs-ssh-form"
          onSubmit={(e) => {
            e.preventDefault();
            submitKnownHost();
          }}
          autoComplete="off"
        >
          <div className="igs-ssh-form-title">Pin a trusted SSH host key</div>
          <div className="igs-ssh-form-grid">
            <div className="igs-field">
              <label htmlFor="igs-kh-host">Host</label>
              <input
                id="igs-kh-host"
                className="igs-input"
                placeholder="github.com"
                value={hostName}
                onChange={(e) => setHostName(e.target.value)}
              />
            </div>
            <div className="igs-field">
              <label htmlFor="igs-kh-type">Key type</label>
              <Select
                id="igs-kh-type"
                value={hostKeyType}
                onChange={setHostKeyType}
                options={[
                  { value: "ssh-ed25519", label: "ssh-ed25519" },
                  { value: "ecdsa-sha2-nistp256", label: "ecdsa-sha2-nistp256" },
                  { value: "ssh-rsa", label: "ssh-rsa" },
                ]}
              />
            </div>
          </div>
          <div className="igs-field">
            <label htmlFor="igs-kh-key">Public key (base64)</label>
            <textarea
              id="igs-kh-key"
              className="igs-textarea igs-mono"
              rows={2}
              spellCheck={false}
              placeholder="AAAAC3NzaC1lZDI1NTE5AAAAI…"
              value={hostKeyBase64}
              onChange={(e) => setHostKeyBase64(e.target.value)}
            />
          </div>
          {hostTouched && hostFormError && (
            <span className="igs-field-hint" style={{ color: "var(--igs-danger)" }}>
              {hostFormError}
            </span>
          )}
          <div className="igs-ssh-form-actions">
            <span className="igs-field-hint">Paste the base64 key field from ssh-keyscan or your Git host documentation.</span>
            <button type="button" className="igs-btn igs-btn-sm" onClick={() => setHostFormOpen(false)} disabled={busy}>
              Cancel
            </button>
            <button type="submit" className="igs-btn igs-btn-primary igs-btn-sm" disabled={busy || (hostTouched && !!hostFormError)}>
              <IconPlus size={12} /> Trust host
            </button>
          </div>
        </form>
      )}

      {hostList.length === 0 ? (
        <div className="igs-card-body" style={{ color: "var(--igs-text-dim)", textAlign: "center", padding: 20 }}>
          No pinned SSH hosts yet. Add your Git server host key to connect over SSH.
        </div>
      ) : (
        <table className="igs-list-table">
          <thead>
            <tr>
              <th>Host</th>
              <th>Key type</th>
              <th>Fingerprint</th>
              <th style={{ textAlign: "right" }}>Actions</th>
            </tr>
          </thead>
          <tbody>
            {hostList.map((entry) => (
              <tr key={`${entry.host}-${entry.keyType}`}>
                <td>
                  <strong>{entry.host}</strong>
                </td>
                <td>
                  <span className="igs-pill" style={{ height: 20 }}>
                    {entry.keyType}
                  </span>
                </td>
                <td className="igs-mono" style={{ fontSize: 11.5, color: "var(--igs-text-muted)", wordBreak: "break-all" }}>
                  {entry.fingerprint}
                </td>
                <td style={{ textAlign: "right" }}>
                  <button
                    type="button"
                    className="igs-btn igs-btn-danger igs-btn-sm igs-btn-icon"
                    disabled={busy}
                    onClick={() => doRemoveKnownHost(entry)}
                    aria-label={`Remove trusted host ${entry.host}`}
                    title="Remove trusted host"
                  >
                    <IconTrash size={12} />
                  </button>
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
    </div>
    </div>
  );
};
