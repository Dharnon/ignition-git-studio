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

export function canOverride(response: ActionResponse): boolean {
  return response.code === "WARNING_DESIGNERS_CONNECTED";
}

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
  const code = response.code;
  const isDesigners = code === "WARNING_DESIGNERS_CONNECTED";
  const isSensitive = code === "WARNING_SENSITIVE";
  const isDenied =
    code === "RBAC_DENIED" ||
    code === "WORKTREE_OWNERSHIP_DENIED" ||
    code === "SELF_APPROVAL_DENIED";
  const invalidJson = code === "INVALID_JSON";
  const isProtected = code === "PROTECTED_MODE";
  const isRolledBack = code === "PROMOTE_ROLLED_BACK";

  const designers: DesignerSessionInfo[] = response.activeDesigners || [];
  const blockedPaths: string[] = response.blockedPaths || [];

  const titleByCode: Record<string, string> = {
    RBAC_DENIED: "Permission denied",
    WORKTREE_OWNERSHIP_DENIED: "Worktree ownership denied",
    SELF_APPROVAL_DENIED: "Self-approval denied",
    INVALID_JSON: "Invalid JSON",
    VALIDATION_FAILED: "Validation failed",
    SECRET_DETECTED: "Secret detected",
    NOT_APPROVED: "Approval required",
    PROMOTE_MODE_DISABLED: "Promote mode disabled",
    STALE_REVISION: "Stale revision",
    LEASE_EXPIRED: "Lease expired",
    RESOURCE_RESERVED: "Resource reserved",
    PAYLOAD_TOO_LARGE: "Payload too large",
    PROMOTE_ROLLED_BACK: "Promotion rolled back",
    WARNING_DESIGNERS_CONNECTED: "Active Designers connected",
    WARNING_SENSITIVE: "Sensitive Ignition files blocked",
    PROTECTED_MODE: "Protected deployment mode",
  };
  const title = titleByCode[code] || "Action blocked";

  return (
    <Modal
      title={title}
      icon={
        isProtected || isDenied ? (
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
            {canOverride(response) ? "Cancel" : "Close"}
          </button>
          {onForceProceed && canOverride(response) && (
            <button
              type="button"
              className="igs-btn igs-btn-warning"
              onClick={onForceProceed}
              disabled={busy}
            >
              {busy ? "Executing..." : "Proceed anyway (Force)"}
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
          <label>Connected Designer sessions ({designers.length})</label>
          {designers.length > 0 ? (
            <ul className="igs-warning-list">
              {designers.map((d) => (
                <li key={d.sessionId}>
                  <span>
                    <strong>{d.username}</strong> — project{" "}
                    <span>{d.projectName || "(none)"}</span>
                  </span>
                  <span style={{ color: "var(--igs-text-dim)", fontSize: 11 }}>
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

      {(isSensitive || code === "SECRET_DETECTED") && blockedPaths.length > 0 && (
        <div className="igs-field">
          <label>Blocked paths ({blockedPaths.length})</label>
          <ul className="igs-warning-list">
            {blockedPaths.map((p) => (
              <li key={p} style={{ color: "var(--igs-danger)" }}>
                {p}
              </li>
            ))}
          </ul>
          <div className="igs-field-hint">
            Remove credentials, secrets, keystores, or Gateway-local state before committing,
            approving, or promoting.
          </div>
        </div>
      )}

      {isRolledBack && (
        <div className="igs-field-hint">
          The promotion failed after merging and the live repository was rolled back to its
          previous commit.
        </div>
      )}
      {isDenied && (
        <div className="igs-field-hint">
          Ask a Gateway administrator or a separate reviewer to perform this action.
        </div>
      )}
      {invalidJson && <div className="igs-field-hint">Correct the JSON syntax before saving.</div>}
      {isProtected && (
        <div className="igs-field-hint">
          This Gateway is running in a protected deployment mode. Destructive Git mutations on the
          live Gateway tree are restricted.
        </div>
      )}
    </Modal>
  );
};
