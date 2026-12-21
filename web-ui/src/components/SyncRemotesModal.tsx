import React, { useEffect, useState } from "react";
import { gitApi } from "../api/gitApi";
import { BranchInfo, OverviewResponse, RepoSummary, StashEntry, StatusResponse } from "../types/git";
import { formatRelativeTime } from "../utils/format";
import { IconCloudSync, IconRefresh, IconStash, IconTrash } from "./Icons";
import { Modal } from "./Modal";
import { RemotesView } from "./RemotesView";
import { ActionRunner, ConfirmRequest, ModalRequest } from "./shared";

interface SyncRemotesModalProps {
  repoId: string;
  overview: OverviewResponse | null;
  activeRepo: RepoSummary | null;
  status: StatusResponse | null;
  branches: BranchInfo[];
  refreshToken: number;
  busy: boolean;
  onAction: ActionRunner;
  onConfirm: (req: ConfirmRequest) => void;
  onOpenModal: (req: ModalRequest) => void;
  onRescan: () => void;
  onClose: () => void;
}

const StashesCard: React.FC<{
  repoId: string;
  dirty: boolean;
  branch: string;
  refreshToken: number;
  busy: boolean;
  onAction: ActionRunner;
  onConfirm: (req: ConfirmRequest) => void;
}> = ({ repoId, dirty, branch, refreshToken, busy, onAction, onConfirm }) => {
  const [stashes, setStashes] = useState<StashEntry[]>([]);
  const [loading, setLoading] = useState(false);

  useEffect(() => {
    let cancelled = false;
    setLoading(true);
    gitApi
      .getStashes(repoId)
      .then((s) => !cancelled && setStashes(s))
      .catch(() => !cancelled && setStashes([]))
      .finally(() => !cancelled && setLoading(false));
    return () => {
      cancelled = true;
    };
  }, [repoId, refreshToken]);

  return (
    <div className="igs-card">
      <div className="igs-card-header">
        <h3 className="igs-card-title">
          <IconStash size={16} /> Stashes
          <span className="igs-pill" style={{ height: 19 }}>
            {stashes.length}
          </span>
          {loading && <IconRefresh size={12} className="igs-spin" />}
        </h3>
        <button
          type="button"
          className="igs-btn igs-btn-sm"
          disabled={busy || !dirty}
          onClick={() =>
            onAction("Stash changes", (force) => gitApi.stashPush(repoId, `WIP on ${branch || "HEAD"}`, true, force), {
              successTitle: "Changes stashed",
            })
          }
        >
          <IconStash size={12} /> Stash Changes
        </button>
      </div>
      {stashes.length === 0 ? (
        <div className="igs-card-body" style={{ color: "var(--igs-text-dim)" }}>
          No stashes.
        </div>
      ) : (
        <table className="igs-list-table">
          <tbody>
            {stashes.map((s) => (
              <tr key={s.ref}>
                <td className="igs-mono" style={{ width: 90, color: "var(--igs-text-dim)", fontSize: 11.5 }}>
                  {s.ref}
                </td>
                <td>{s.message}</td>
                <td style={{ width: 90, color: "var(--igs-text-dim)", fontSize: 11.5 }}>{formatRelativeTime(s.epochSeconds)}</td>
                <td style={{ textAlign: "right", whiteSpace: "nowrap", width: 100 }}>
                  <span style={{ display: "inline-flex", gap: 4 }}>
                    <button
                      type="button"
                      className="igs-btn igs-btn-sm"
                      disabled={busy}
                      onClick={() =>
                        onAction(`Pop ${s.ref}`, (force) => gitApi.stashPop(repoId, s.ref, s.index, force), {
                          successTitle: "Stash applied",
                        })
                      }
                    >
                      Pop
                    </button>
                    <button
                      type="button"
                      className="igs-btn igs-btn-ghost igs-btn-icon igs-btn-sm"
                      disabled={busy}
                      title="Drop stash"
                      aria-label={`Drop ${s.ref}`}
                      onClick={() =>
                        onConfirm({
                          title: "Drop Stash",
                          message: (
                            <>
                              Permanently delete <span className="igs-mono">{s.ref}</span> “{s.message}”?
                            </>
                          ),
                          confirmLabel: "Drop",
                          tone: "danger",
                          onConfirm: () => {
                            onAction(`Drop ${s.ref}`, () => gitApi.stashDrop(repoId, s.ref, s.index));
                          },
                        })
                      }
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

/** Sync hub opened from the top bar: remotes, fetch/pull/push, stashes, Designers, engine & safety. */
export const SyncRemotesModal: React.FC<SyncRemotesModalProps> = (props) => {
  const { repoId, status, activeRepo, refreshToken, busy, onAction, onConfirm, onClose } = props;
  const dirty = (status?.files.length ?? 0) + (status?.hiddenMetadataCount ?? 0) > 0;
  return (
    <Modal title="Sync & Remotes" icon={<IconCloudSync size={16} />} onClose={onClose} maxWidth={980} wide>
      <RemotesView
        repoId={repoId}
        overview={props.overview}
        activeRepo={activeRepo}
        status={status}
        branches={props.branches}
        refreshToken={refreshToken}
        busy={busy}
        onAction={onAction}
        onConfirm={onConfirm}
        onOpenModal={props.onOpenModal}
        onRescan={props.onRescan}
      >
        <StashesCard
          repoId={repoId}
          dirty={dirty}
          branch={status?.branch || activeRepo?.branch || ""}
          refreshToken={refreshToken}
          busy={busy}
          onAction={onAction}
          onConfirm={onConfirm}
        />
      </RemotesView>
    </Modal>
  );
};
