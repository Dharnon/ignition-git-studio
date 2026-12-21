import React, { useEffect } from "react";
import { ActionResponse, DesignerSessionInfo } from "../types/git";
import { IconAlert, IconClose, IconShield, IconUsers } from "./Icons";

interface ModalProps {
  title: string;
  icon?: React.ReactNode;
  onClose: () => void;
  footer?: React.ReactNode;
  maxWidth?: number;
  /** Tall, scrollable body for hub-style dialogs (Sync & Remotes). */
  wide?: boolean;
  children: React.ReactNode;
}

export const Modal: React.FC<ModalProps> = ({
  title,
  icon,
  onClose,
  footer,
  maxWidth = 480,
  wide = false,
  children,
}) => {
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if (e.key === "Escape") {
        onClose();
      }
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [onClose]);

  return (
    <div
      className="igs-modal-backdrop"
      onMouseDown={(e) => {
        if (e.target === e.currentTarget) onClose();
      }}
    >
      <div
        className={`igs-modal ${wide ? "igs-modal-wide" : ""}`}
        style={{ maxWidth }}
        role="dialog"
        aria-modal="true"
        aria-label={title}
      >
        <div className="igs-modal-head">
          <h3 className="igs-modal-title">
            {icon}
            <span>{title}</span>
          </h3>
          <button
            type="button"
            className="igs-btn igs-btn-ghost igs-btn-icon igs-btn-sm"
            onClick={onClose}
            aria-label="Close modal"
          >
            <IconClose size={14} />
          </button>
        </div>
        <div className="igs-modal-body">{children}</div>
        {footer && <div className="igs-modal-foot">{footer}</div>}
      </div>
    </div>
  );
};

interface SafetyWarningModalProps {
  response: ActionResponse;
  actionLabel: string;
  busy?: boolean;
  onCancel: () => void;
  onForceProceed?: () => void;
}

export const SafetyWarningModal: React.FC<SafetyWarningModalProps> = ({
  response,
  actionLabel,
  busy = false,
  onCancel,
  onForceProceed,
}) => {
  const isDesigners = response.code === "WARNING_DESIGNERS_CONNECTED";
  const isSensitive = response.code === "WARNING_SENSITIVE";
  const isProtected = response.code === "PROTECTED_MODE";

  const designers: DesignerSessionInfo[] = response.activeDesigners || [];
  const blockedPaths: string[] = response.blockedPaths || [];

  const title = isDesigners
    ? "Active Designers Connected"
    : isSensitive
    ? "Sensitive Ignition Files Blocked"
    : isProtected
    ? "Protected Deployment Mode"
    : "Action Blocked";

  return (
    <Modal
      title={title}
      icon={
        isProtected ? (
          <IconShield size={16} />
        ) : isDesigners ? (
          <IconUsers size={16} />
        ) : (
          <IconAlert size={16} />
        )
      }
      onClose={onCancel}
      maxWidth={540}
      footer={
        <>
          <button type="button" className="igs-btn" onClick={onCancel} disabled={busy}>
            Cancel
          </button>
          {onForceProceed && !isProtected && (
            <button
              type="button"
              className="igs-btn igs-btn-warning"
              onClick={onForceProceed}
              disabled={busy}
            >
              {busy ? "Executing..." : "Proceed Anyway (Force)"}
            </button>
          )}
        </>
      }
    >
      <div style={{ fontSize: 13, color: "var(--igs-text)" }}>
        {response.message || `Safety guard paused "${actionLabel}".`}
      </div>
      {response.detail && (
        <div style={{ fontSize: 12, color: "var(--igs-text-muted)" }}>{response.detail}</div>
      )}

      {isDesigners && (
        <div className="igs-field">
          <label>Connected Designer Sessions ({designers.length})</label>
          {designers.length > 0 ? (
            <ul className="igs-warning-list">
              {designers.map((d) => (
                <li key={d.sessionId}>
                  <span>
                    <strong>{d.username}</strong> — project{" "}
                    <span className="igs-mono">{d.projectName || "(none)"}</span>
                  </span>
                  <span className="igs-mono" style={{ color: "var(--igs-text-dim)", fontSize: 11 }}>
                    {d.remoteAddress}
                  </span>
                </li>
              ))}
            </ul>
          ) : (
            <div className="igs-field-hint">
              One or more Designers are currently open on this Gateway. Mutating live files may
              overwrite unsaved Designer edits unless coordinated.
            </div>
          )}
        </div>
      )}

      {isSensitive && blockedPaths.length > 0 && (
        <div className="igs-field">
          <label>Blocked Sensitive Paths ({blockedPaths.length})</label>
          <ul className="igs-warning-list">
            {blockedPaths.map((p) => (
              <li key={p} className="igs-mono" style={{ color: "var(--igs-danger)" }}>
                {p}
              </li>
            ))}
          </ul>
          <div className="igs-field-hint">
            Staging Gateway credentials, internal databases, keystores, or worktree folders can
            expose secrets or corrupt repositories. Only force-stage if you are certain.
          </div>
        </div>
      )}

      {isProtected && (
        <div className="igs-field-hint">
          This Gateway is running in a protected deployment mode. Destructive Git mutations on the
          live Gateway tree are restricted.
        </div>
      )}
    </Modal>
  );
};
