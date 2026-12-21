import React from "react";
import { ToastMessage } from "../types/git";
import { IconAlert, IconCheck, IconClose, IconRefresh, IconSpark } from "./Icons";

interface ToastStackProps {
  toasts: ToastMessage[];
  onDismiss: (id: string) => void;
}

export const ToastStack: React.FC<ToastStackProps> = ({ toasts, onDismiss }) => {
  if (toasts.length === 0) {
    return null;
  }

  return (
    <div className="igs-toast-stack" role="status" aria-live="polite">
      {toasts.map((toast) => (
        <div key={toast.id} className={`igs-toast igs-toast-${toast.tone}`}>
          <span
            style={{
              marginTop: 2,
              color:
                toast.tone === "success"
                  ? "var(--igs-success)"
                  : toast.tone === "warning"
                  ? "var(--igs-amber)"
                  : toast.tone === "error"
                  ? "var(--igs-danger)"
                  : "var(--igs-accent)",
            }}
          >
            {toast.tone === "success" ? (
              <IconCheck size={15} />
            ) : toast.tone === "error" || toast.tone === "warning" ? (
              <IconAlert size={15} />
            ) : (
              <IconSpark size={15} />
            )}
          </span>
          <div className="igs-toast-content">
            <div className="igs-toast-title">{toast.title}</div>
            {toast.detail && <div className="igs-toast-detail">{toast.detail}</div>}
            {toast.rescanned && (
              <div style={{ marginTop: 5 }}>
                <span className="igs-pill igs-pill-teal" style={{ height: 19, fontSize: 10.5 }}>
                  <IconRefresh size={11} /> Gateway 8.3 Rescanned
                </span>
              </div>
            )}
          </div>
          <button
            type="button"
            className="igs-btn igs-btn-ghost igs-btn-icon igs-btn-sm"
            onClick={() => onDismiss(toast.id)}
            aria-label="Dismiss notification"
          >
            <IconClose size={13} />
          </button>
        </div>
      ))}
    </div>
  );
};
