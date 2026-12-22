/**
 * Standalone interactive preview of Ignition Git Studio.
 *
 * Mounts GitStudioApp into #root with the stateful in-memory Gateway mock
 * (window.__IGS_MOCK_API__, see src/mock/mockGateway.ts) so every view can be explored
 * without an Ignition 8.3 Gateway login. Nothing here ships in the Gateway UMD bundle.
 */
import React, { useState } from "react";
import { createRoot } from "react-dom/client";
import "./styles/gitStudio.css";
import { IconAlert, IconChevronDown, IconChevronRight, IconRefresh, IconUsers } from "./components/Icons";
import { GitStudioApp } from "./App";
import {
  connectedDesignerCount,
  installMockGateway,
  resetMockWorld,
  startDemoMergeConflict,
  toggleDesigners,
} from "./mock/mockGateway";

installMockGateway();

/* ======================================================================== */
/* Demo control panel (outside .igs-root on purpose: preview-only chrome)   */
/* ======================================================================== */

/** Asks the app to reload (same as pressing Alt+R) after the mock state changed behind its back. */
function refreshApp(): void {
  window.dispatchEvent(new KeyboardEvent("keydown", { code: "KeyR", key: "r", altKey: true, bubbles: true }));
}

const DemoPanel: React.FC = () => {
  const [open, setOpen] = useState(false);
  const [designers, setDesigners] = useState(connectedDesignerCount);
  const [mergeNote, setMergeNote] = useState<string | null>(null);
  const btn: React.CSSProperties = {
    font: "inherit",
    padding: "5px 9px",
    borderRadius: 5,
    border: 0,
    background: "rgba(255,255,255,0.06)",
    display: "flex",
    alignItems: "center",
    gap: 5,
    color: "#e6edf3",
    cursor: "pointer",
    textAlign: "left",
  };
  return (
    <div
      style={{
        position: "fixed",
        right: 12,
        bottom: 12,
        zIndex: 9999,
        background: "rgba(20,23,28,0.94)",
        border: 0,
        borderRadius: 8,
        padding: open ? 10 : 6,
        color: "#9aa4b2",
        font: '12px "Inter Variable", "Inter", "Switzer", -apple-system, BlinkMacSystemFont, "Segoe UI", sans-serif',
        display: "flex",
        flexDirection: "column",
        gap: 6,
        boxShadow: "0 8px 24px rgba(0,0,0,0.45)",
        maxWidth: 250,
      }}
    >
      <button type="button" style={{ ...btn, background: "transparent", border: "none", padding: 0, color: "#ddd", fontWeight: 500 }} onClick={() => setOpen(!open)}>
        {open ? <IconChevronDown /> : <IconChevronRight />} Demo
      </button>
      {open && (
        <>
          <span>Every action mutates in-memory state. Designer-guarded actions trigger the safety modal.</span>
          <button
            type="button"
            style={btn}
            onClick={() => setDesigners(toggleDesigners())}
          >
            <IconUsers /> {designers ? `${designers} Designers connected — disconnect` : "No Designers — connect 2"}
          </button>
          <button
            type="button"
            style={{ ...btn, color: "#fca5a5" }}
            onClick={() => {
              setMergeNote(startDemoMergeConflict());
              refreshApp();
            }}
            title="Merges agent/claude/alarm-banner-kpi into main, which also changed AlarmBanner"
          >
            <IconAlert /> Simulate merge conflict (AlarmBanner)
          </button>
          {mergeNote && <span style={{ fontSize: 11, color: "#fca5a5" }}>{mergeNote} — use the red sidebar banner.</span>}
          <button
            type="button"
            style={btn}
            onClick={() => {
              resetMockWorld();
              window.location.reload();
            }}
          >
            <IconRefresh /> Reset demo data
          </button>
          <span style={{ fontSize: 11 }}>Changes view - stage the MES_DB config to see the sensitive-file guard.</span>
          <span style={{ fontSize: 11 }}>
            Claude worktree - “Apply &amp; Merge to Live” also hits the conflict; select a view.json for the Semantic diff.
          </span>
        </>
      )}
    </div>
  );
};

const container = document.getElementById("root");
if (container) {
  createRoot(container).render(
    <React.StrictMode>
      <div style={{ height: "100vh", display: "flex", flexDirection: "column" }}>
        <style>{`.igs-root { height: 100vh !important; min-height: 100vh !important; }`}</style>
        <GitStudioApp />
      </div>
      <DemoPanel />
    </React.StrictMode>
  );
}
