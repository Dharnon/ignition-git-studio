import React, { useEffect, useState } from "react";
import { gitApi } from "../api/gitApi";
import { ActionResponse, SshKeyInfo } from "../types/git";
import { copyToClipboard, formatAbsoluteTime, formatRelativeTime } from "../utils/format";
import { IconCheck, IconCopy, IconImport, IconKey, IconLock, IconPlus, IconRefresh, IconTrash } from "./Icons";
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
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [form, setForm] = useState<FormMode>("none");
  const [label, setLabel] = useState("");
  const [passphrase, setPassphrase] = useState("");
  const [privateKey, setPrivateKey] = useState("");
  const [touched, setTouched] = useState(false);
  const [copiedId, setCopiedId] = useState<string | null>(null);
  const [freshId, setFreshId] = useState<string | null>(null);

  useEffect(() => {
    let cancelled = false;
    setLoading(true);
    setError(null);
    gitApi
      .getSshKeys()
      .then((k) => !cancelled && setKeys(k))
      .catch((e) => !cancelled && setError(errMsg(e)))
      .finally(() => !cancelled && setLoading(false));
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
      title: "Delete SSH Key",
      message: (
        <>
          Delete <strong>{k.label}</strong> (<span className="igs-mono">{k.fingerprint}</span>) from the Gateway? Remotes using
          it will fail to authenticate until another key is assigned. Remember to remove the public key from GitHub / GitLab
          as well.
        </>
      ),
      confirmLabel: "Delete Key",
      tone: "danger",
      onConfirm: () => {
        onAction(`Delete SSH key ${k.label}`, () => gitApi.deleteSshKey(k.id), { successTitle: `SSH key “${k.label}” deleted` });
      },
    });

  const list = keys || [];

  return (
    <div className="igs-card">
      <div className="igs-card-header">
        <div>
          <h3 className="igs-card-title">
            <IconKey size={16} /> SSH Keys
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
            <IconImport size={12} /> Import Key
          </button>
          <button
            type="button"
            className="igs-btn igs-btn-primary igs-btn-sm"
            disabled={busy}
            onClick={() => openForm("generate")}
            aria-expanded={form === "generate"}
          >
            <IconPlus size={12} /> Generate Ed25519 Key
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
                className="igs-input igs-mono"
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
                  <div className="igs-mono igs-truncate igs-ssh-pub" title={k.publicKey}>
                    {k.publicKey}
                  </div>
                </td>
                <td>
                  <span className="igs-pill igs-mono" style={{ height: 20 }}>
                    {k.algorithm}
                  </span>
                </td>
                <td className="igs-mono" style={{ fontSize: 11.5, color: "var(--igs-text-muted)", wordBreak: "break-all" }}>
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
                          <IconCopy size={12} /> Copy Public Key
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
  );
};
