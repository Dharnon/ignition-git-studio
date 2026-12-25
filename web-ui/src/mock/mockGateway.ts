/**
 * Stateful in-memory mock of the Ignition Git Studio Gateway API (`/data/git-studio/api`).
 * Used only by the standalone preview (src/standalone.tsx); never imported by src/index.ts,
 * so it does not ship in the Gateway UMD bundle.
 */
import type {
  ActionResponse,
  AgentClaimResponse,
  AgentManifestResponse,
  AgentWorktreeInfo,
  BranchInfo,
  CommitDetailResponse,
  CommitInfo,
  ConflictFile,
  ConflictListResponse,
  DesignerSessionInfo,
  DiffLine,
  DiffResponse,
  FileChange,
  GraphEdge,
  GraphResponse,
  GraphRow,
  KnownHostEntry,
  MergePreviewResult,
  OverviewResponse,
  PrLinkInfo,
  RefBadge,
  RemoteInfo,
  RepoSummary,
  ResourceGroup,
  ResourceScope,
  SemanticChange,
  SemanticDiffResponse,
  SshKeyInfo,
  StashEntry,
  StatusResponse,
  ValidationReport,
  VisualPreviewCapture,
  VisualPreviewResponse,
  WorktreeInfo,
  WorktreeResourceInfo,
} from "../types/git";
import type { MockApiHandler } from "../api/gitApi";

/* ======================================================================== */
/* Utilities                                                                */
/* ======================================================================== */

const NOW = Math.floor(Date.now() / 1000);
const H = 3600;
const D = 86400;

function fakeSha(seed: string): string {
  let out = "";
  let h = 2166136261;
  for (let round = 0; out.length < 40; round++) {
    for (let i = 0; i < seed.length; i++) {
      h ^= seed.charCodeAt(i) + round * 31;
      h = Math.imul(h, 16777619) >>> 0;
    }
    out += h.toString(16).padStart(8, "0");
  }
  return out.slice(0, 40);
}

let shaCounter = 0;
const newSha = (hint: string) => fakeSha(`${hint}-${Date.now()}-${shaCounter++}`);

function sleep(min = 90, max = 320): Promise<void> {
  return new Promise((r) => setTimeout(r, min + Math.random() * (max - min)));
}

function clone<T>(v: T): T {
  return JSON.parse(JSON.stringify(v)) as T;
}

/* ======================================================================== */
/* Ignition resource classification                                         */
/* ======================================================================== */

const CONFIG_TYPE_LABELS: Record<string, string> = {
  "opc-ua-connection": "OPC UA Connection",
  "tag-provider": "Tag Provider",
  "database-connection": "Database Connection",
  "alarm-journal": "Alarm Journal",
  "identity-provider": "Identity Provider",
  "gateway-network-outgoing": "Gateway Network",
};

interface ResourceMeta {
  key: string;
  category: string;
  displayName: string;
  scope: ResourceScope;
}

function classify(path: string): ResourceMeta {
  const parts = path.split("/");
  const dir = parts.slice(0, -1).join("/");
  if (parts[0] === "projects" && parts.length > 3) {
    const project = parts[1];
    const viewsIdx = parts.indexOf("views");
    if (parts[2] === "com.inductiveautomation.perspective" && viewsIdx > 0) {
      return {
        key: dir,
        category: "Perspective View",
        displayName: `${project} › ${parts.slice(viewsIdx + 1, -1).join("/")}`,
        scope: "PROJECT",
      };
    }
    if (parts[3] === "script-python") {
      return {
        key: dir,
        category: "Script Library",
        displayName: `${project} › ${parts.slice(4, -1).join(".")}`,
        scope: "PROJECT",
      };
    }
    if (parts[3] === "named-query") {
      return {
        key: dir,
        category: "Named Query",
        displayName: `${project} › ${parts.slice(4, -1).join("/")}`,
        scope: "PROJECT",
      };
    }
    return { key: dir, category: "Project Resource", displayName: `${project} › ${parts.slice(2, -1).join("/")}`, scope: "PROJECT" };
  }
  if (parts[0] === "config" && parts[1] === "resources" && parts.length >= 6) {
    const mode = parts[2];
    const type = parts[4];
    return {
      key: dir,
      category: CONFIG_TYPE_LABELS[type] || type,
      displayName: `${parts[5]}${mode !== "core" ? ` (${mode})` : ""}`,
      scope: mode === "core" ? "CONFIG_CORE" : mode === "local" ? "CONFIG_LOCAL" : "CONFIG_MODE",
    };
  }
  return { key: path, category: "File", displayName: path, scope: "OTHER" };
}

const isMetadata = (path: string) => /(^|\/)(resource\.json|thumbnail\.png)$/.test(path);

function languageOf(path: string): string {
  if (path.endsWith(".json")) return "json";
  if (path.endsWith(".py")) return "python";
  if (path.endsWith(".sql")) return "sql";
  if (path.endsWith(".xml")) return "xml";
  if (path.endsWith(".css")) return "css";
  return "text";
}

/* ======================================================================== */
/* Diff engine (LCS + hunks + inline word spans)                            */
/* ======================================================================== */

function diffLines(a: string[], b: string[]): { kind: "CONTEXT" | "ADD" | "DELETE"; text: string; o: number | null; n: number | null }[] {
  const n = a.length;
  const m = b.length;
  const dp: number[][] = Array.from({ length: n + 1 }, () => new Array<number>(m + 1).fill(0));
  for (let i = n - 1; i >= 0; i--) {
    for (let j = m - 1; j >= 0; j--) {
      dp[i][j] = a[i] === b[j] ? dp[i + 1][j + 1] + 1 : Math.max(dp[i + 1][j], dp[i][j + 1]);
    }
  }
  const out: { kind: "CONTEXT" | "ADD" | "DELETE"; text: string; o: number | null; n: number | null }[] = [];
  let i = 0;
  let j = 0;
  while (i < n && j < m) {
    if (a[i] === b[j]) {
      out.push({ kind: "CONTEXT", text: a[i], o: i + 1, n: j + 1 });
      i++;
      j++;
    } else if (dp[i + 1][j] >= dp[i][j + 1]) {
      out.push({ kind: "DELETE", text: a[i], o: i + 1, n: null });
      i++;
    } else {
      out.push({ kind: "ADD", text: b[j], o: null, n: j + 1 });
      j++;
    }
  }
  while (i < n) {
    out.push({ kind: "DELETE", text: a[i], o: i + 1, n: null });
    i++;
  }
  while (j < m) {
    out.push({ kind: "ADD", text: b[j], o: null, n: j + 1 });
    j++;
  }
  return out;
}

function inlineSpan(a: string, b: string): [string | null, string | null] {
  let p = 0;
  while (p < a.length && p < b.length && a[p] === b[p]) p++;
  let s = 0;
  while (s < a.length - p && s < b.length - p && a[a.length - 1 - s] === b[b.length - 1 - s]) s++;
  const aSpan = a.length - s > p ? JSON.stringify([{ start: p, end: a.length - s }]) : null;
  const bSpan = b.length - s > p ? JSON.stringify([{ start: p, end: b.length - s }]) : null;
  // Skip when the whole line changed (no useful word highlight)
  const ratioA = (a.length - s - p) / Math.max(1, a.length);
  const ratioB = (b.length - s - p) / Math.max(1, b.length);
  return [ratioA < 0.85 ? aSpan : null, ratioB < 0.85 ? bSpan : null];
}

function makeDiff(
  repoId: string,
  path: string,
  oldText: string | null,
  newText: string | null,
  oldLabel: string,
  newLabel: string
): DiffResponse {
  const binary = path.endsWith(".png");
  const base: DiffResponse = {
    repoId,
    path,
    oldLabel,
    newLabel,
    language: languageOf(path),
    binary,
    truncated: false,
    additions: 0,
    deletions: 0,
    oldContent: oldText,
    newContent: newText,
    lines: [],
  };
  if (binary) return base;

  const a = oldText ? oldText.replace(/\n$/, "").split("\n") : [];
  const b = newText ? newText.replace(/\n$/, "").split("\n") : [];
  const raw = diffLines(a, b);
  const CONTEXT = 3;
  const changedIdx = raw.map((l, i) => (l.kind !== "CONTEXT" ? i : -1)).filter((i) => i >= 0);
  if (changedIdx.length === 0) return base;

  // Build hunk ranges
  const ranges: [number, number][] = [];
  for (const idx of changedIdx) {
    const s = Math.max(0, idx - CONTEXT);
    const e = Math.min(raw.length - 1, idx + CONTEXT);
    const last = ranges[ranges.length - 1];
    if (last && s <= last[1] + 1) last[1] = Math.max(last[1], e);
    else ranges.push([s, e]);
  }

  const lines: DiffLine[] = [];
  lines.push({ kind: "HEADER", oldLineNumber: null, newLineNumber: null, text: `diff --git a/${path} b/${path}`, inlineSpansJson: null });
  for (const [s, e] of ranges) {
    const slice = raw.slice(s, e + 1);
    const oStart = slice.find((l) => l.o !== null)?.o ?? 0;
    const nStart = slice.find((l) => l.n !== null)?.n ?? 0;
    const oCount = slice.filter((l) => l.kind !== "ADD").length;
    const nCount = slice.filter((l) => l.kind !== "DELETE").length;
    lines.push({
      kind: "HUNK",
      oldLineNumber: null,
      newLineNumber: null,
      text: `@@ -${oStart},${oCount} +${nStart},${nCount} @@`,
      inlineSpansJson: null,
    });
    const hunkLines: DiffLine[] = slice.map((l) => ({
      kind: l.kind,
      oldLineNumber: l.o,
      newLineNumber: l.n,
      text: l.text,
      inlineSpansJson: null,
    }));
    // Pair DELETE runs with following ADD runs for inline spans
    for (let k = 0; k < hunkLines.length; ) {
      if (hunkLines[k].kind !== "DELETE") {
        k++;
        continue;
      }
      let dEnd = k;
      while (dEnd < hunkLines.length && hunkLines[dEnd].kind === "DELETE") dEnd++;
      let aEnd = dEnd;
      while (aEnd < hunkLines.length && hunkLines[aEnd].kind === "ADD") aEnd++;
      const pairs = Math.min(dEnd - k, aEnd - dEnd);
      for (let p = 0; p < pairs; p++) {
        const del = hunkLines[k + p];
        const add = hunkLines[dEnd + p];
        const [ds, as] = inlineSpan(del.text, add.text);
        del.inlineSpansJson = ds;
        add.inlineSpansJson = as;
      }
      k = aEnd;
    }
    lines.push(...hunkLines);
  }
  base.lines = lines;
  base.additions = raw.filter((l) => l.kind === "ADD").length;
  base.deletions = raw.filter((l) => l.kind === "DELETE").length;
  return base;
}

/* ======================================================================== */
/* Realistic Ignition 8.3 content                                           */
/* ======================================================================== */

const P = "projects/SCADA_Main";
const PV = `${P}/com.inductiveautomation.perspective/views`;
const SP = `${P}/ignition/script-python`;
const NQ = `${P}/ignition/named-query`;
const CFG = "config/resources";

const PATHS = {
  mainView: `${PV}/MainView/view.json`,
  mainViewRes: `${PV}/MainView/resource.json`,
  mainViewThumb: `${PV}/MainView/thumbnail.png`,
  alarmBanner: `${PV}/Alarms/AlarmBanner/view.json`,
  alarmBannerRes: `${PV}/Alarms/AlarmBanner/resource.json`,
  oeeDash: `${PV}/OEE/Dashboard/view.json`,
  oeeDashRes: `${PV}/OEE/Dashboard/resource.json`,
  navDock: `${PV}/Navigation/Dock/view.json`,
  formatting: `${SP}/core/util/formatting/code.py`,
  alarmAck: `${SP}/alarms/ack/code.py`,
  oeeCalc: `${SP}/oee/calc/code.py`,
  kpiStrip: `${PV}/Alarms/KpiStrip/view.json`,
  kpiStripRes: `${PV}/Alarms/KpiStrip/resource.json`,
  nqAlarms: `${NQ}/Alarms/GetActiveAlarms/query.sql`,
  nqOee: `${NQ}/OEE/OEE_ByLine/query.sql`,
  nqDowntime: `${NQ}/Production/GetDowntimeEvents/query.sql`,
  nqDowntimeRes: `${NQ}/Production/GetDowntimeEvents/resource.json`,
  opcKepware: `${CFG}/core/ignition/opc-ua-connection/Kepware/config.json`,
  tagProvider: `${CFG}/core/ignition/tag-provider/default/config.json`,
  dbMes: `${CFG}/core/ignition/database-connection/MES_DB/config.json`,
  dbMesDev: `${CFG}/dev/ignition/database-connection/MES_DB/config.json`,
  gitignore: ".gitignore",
};

function viewJson(opts: { name: string; bg?: string; children: string; width?: number; params?: string }): string {
  return `{
  "custom": {},
  "params": {
${opts.params || `    "lineId": "L1"`}
  },
  "props": {
    "defaultSize": {
      "height": 900,
      "width": ${opts.width ?? 1600}
    }
  },
  "root": {
    "children": [
${opts.children}
    ],
    "meta": {
      "name": "root"
    },
    "props": {
      "direction": "column",
      "style": {
        "backgroundColor": "${opts.bg || "#10161F"}"
      }
    },
    "type": "ia.container.flex"
  }
}
`;
}

const headerChild = (title: string, color = "#1B2430") => `      {
        "meta": {
          "name": "Header"
        },
        "position": {
          "basis": "64px"
        },
        "props": {
          "text": "${title}",
          "style": {
            "backgroundColor": "${color}",
            "fontSize": "20px"
          }
        },
        "type": "ia.display.label"
      }`;

const dockChild = (collapsed: boolean, icons = "material/menu") => `      {
        "meta": {
          "name": "NavDock"
        },
        "props": {
          "path": "Navigation/Dock",
          "params": {
            "collapsed": ${collapsed},
            "icon": "${icons}"
          }
        },
        "type": "ia.display.view"
      }`;

const bannerRef = `      {
        "meta": {
          "name": "AlarmBanner"
        },
        "position": {
          "basis": "44px"
        },
        "props": {
          "path": "Alarms/AlarmBanner"
        },
        "type": "ia.display.view"
      }`;

const MAIN_V1 = viewJson({ name: "MainView", children: [headerChild("Plant Overview"), dockChild(false)].join(",\n") });
const MAIN_V2 = viewJson({ name: "MainView", children: [headerChild("Plant Overview"), bannerRef, dockChild(false)].join(",\n") });
const MAIN_V3 = viewJson({
  name: "MainView",
  children: [headerChild("Plant Overview"), bannerRef, dockChild(false, "material/space_dashboard")].join(",\n"),
});
const MAIN_WORK = viewJson({
  name: "MainView",
  bg: "#0D1117",
  width: 1920,
  children: [headerChild("Plant Overview — Line {view.params.lineId}", "#162030"), bannerRef, dockChild(true, "material/space_dashboard")].join(",\n"),
  params: `    "lineId": "L1",\n    "shift": "A"`,
});

const resourceJson = (actor: string, ts: string) => `{
  "scope": "G",
  "version": 1,
  "restricted": false,
  "overridable": true,
  "files": [
    "view.json",
    "thumbnail.png"
  ],
  "attributes": {
    "lastModification": {
      "actor": "${actor}",
      "timestamp": "${ts}"
    },
    "lastModificationSignature": "${fakeSha(actor + ts).slice(0, 32)}"
  }
}
`;

const BANNER_V1 = `{
  "custom": {
    "severityColors": {
      "critical": "#E5484D",
      "high": "#F76B15",
      "medium": "#FFC53D",
      "low": "#3E9BFF"
    }
  },
  "props": {
    "defaultSize": {
      "height": 44
    }
  },
  "root": {
    "children": [],
    "meta": {
      "name": "root"
    },
    "props": {
      "direction": "row",
      "justify": "space-between"
    },
    "type": "ia.container.flex"
  }
}
`;
const BANNER_V2 = BANNER_V1.replace(
  `"children": [],`,
  `"children": [
      {
        "events": {
          "dom": {
            "onClick": {
              "config": {
                "script": "\\talarms.ack.acknowledgeVisible(self.view.custom.eventIds)"
              },
              "scope": "G",
              "type": "script"
            }
          }
        },
        "meta": {
          "name": "AckButton"
        },
        "props": {
          "text": "Acknowledge"
        },
        "type": "ia.input.button"
      }
    ],`
);
const BANNER_V3 = BANNER_V2.replace(`"text": "Acknowledge"`, `"text": "Acknowledge",\n          "secondaryText": "Shelve 15 min"`);

const FORMAT_V1 = `# core.util.formatting - shared display helpers for Perspective bindings
import system


def formatDuration(seconds):
    """Return H:MM:SS for a duration in seconds."""
    seconds = int(seconds or 0)
    h, rem = divmod(seconds, 3600)
    m, s = divmod(rem, 60)
    return "%d:%02d:%02d" % (h, m, s)


def formatPercent(value, digits=1):
    if value is None:
        return "--"
    return ("%." + str(digits) + "f%%") % (value * 100.0)
`;
const FORMAT_WORK = `# core.util.formatting - shared display helpers for Perspective bindings
import system

UNITS = {"kW": 1000.0, "MW": 1000000.0}


def formatDuration(seconds):
    """Return H:MM:SS for a duration in seconds (negative values clamp to zero)."""
    seconds = max(0, int(seconds or 0))
    h, rem = divmod(seconds, 3600)
    m, s = divmod(rem, 60)
    return "%d:%02d:%02d" % (h, m, s)


def formatPercent(value, digits=2):
    if value is None:
        return "--"
    return ("%." + str(digits) + "f%%") % (value * 100.0)


def formatEngineering(value, unit="kW"):
    """Scale a raw watt value into kW / MW for HMI labels."""
    return "%.2f %s" % (float(value) / UNITS.get(unit, 1.0), unit)
`;

const ACK_V1 = `# alarms.ack - acknowledgement helpers used by Alarms/AlarmBanner
import system

logger = system.util.getLogger("alarms.ack")


def acknowledgeVisible(eventIds, note="Ack from banner"):
    if not eventIds:
        return 0
    system.alarm.acknowledge(eventIds, note)
    logger.info("Acknowledged %d alarm(s)" % len(eventIds))
    return len(eventIds)
`;
const ACK_V2 = ACK_V1 + `

def shelve(paths, minutes=15):
    system.alarm.shelve(path=paths, timeoutMinutes=minutes)
    logger.info("Shelved %d alarm(s) for %d min" % (len(paths), minutes))
`;
const ACK_WORK = ACK_V2.replace(`def acknowledgeVisible(eventIds, note="Ack from banner"):
    if not eventIds:
        return 0`, `def acknowledgeVisible(eventIds, note="Ack from banner", user=None):
    if not eventIds:
        return 0
    if user:
        note = "%s (%s)" % (note, user)`).replace(`minutes=15`, `minutes=30`);

const NQ_ALARMS_V1 = `-- Alarms/GetActiveAlarms
-- Params: :area (String), :minPriority (Int4)
SELECT eventid,
       source,
       displaypath,
       priority,
       eventtime
FROM alarm_events
WHERE area = :area
  AND priority >= :minPriority
ORDER BY eventtime DESC
`;
const NQ_ALARMS_WORK = `-- Alarms/GetActiveAlarms
-- Params: :area (String), :minPriority (Int4), :maxRows (Int4)
SELECT TOP (:maxRows)
       eventid,
       source,
       displaypath,
       priority,
       eventtime,
       ackby
FROM alarm_events
WHERE area = :area
  AND priority >= :minPriority
  AND cleared IS NULL
ORDER BY priority DESC, eventtime DESC
`;

const NQ_OEE_V1 = `-- OEE/OEE_ByLine
SELECT line_id,
       SUM(run_seconds) / NULLIF(SUM(planned_seconds), 0) AS availability,
       SUM(good_count) / NULLIF(SUM(total_count), 0) AS quality
FROM oee_shift_summary
WHERE shift_start BETWEEN :start AND :end
GROUP BY line_id
`;
const NQ_OEE_V2 = NQ_OEE_V1.replace(
  `       SUM(good_count) / NULLIF(SUM(total_count), 0) AS quality`,
  `       SUM(ideal_cycle * total_count) / NULLIF(SUM(run_seconds), 0) AS performance,\n       SUM(good_count) / NULLIF(SUM(total_count), 0) AS quality`
);

const NQ_DOWNTIME = `-- Production/GetDowntimeEvents
-- Params: :lineId (String), :since (DateTime)
SELECT d.event_id,
       d.line_id,
       r.reason_code,
       r.description,
       d.start_time,
       DATEDIFF(second, d.start_time, COALESCE(d.end_time, GETDATE())) AS duration_s
FROM downtime_events d
LEFT JOIN downtime_reasons r ON r.reason_id = d.reason_id
WHERE d.line_id = :lineId
  AND d.start_time >= :since
ORDER BY d.start_time DESC
`;

const OPC_V1 = `{
  "name": "Kepware",
  "description": "KEPServerEX 6 - plant floor PLCs",
  "enabled": true,
  "profile": {
    "type": "com.inductiveautomation.OpcUaServerType"
  },
  "settings": {
    "endpoint": {
      "discoveryUrl": "opc.tcp://kepware01.plant.local:49320",
      "securityPolicy": "Basic256Sha256",
      "securityMode": "SignAndEncrypt"
    },
    "advanced": {
      "connectTimeout": 30000,
      "requestTimeout": 60000,
      "maxPerOperation": 8192
    }
  }
}
`;

const TAGPROV_V1 = `{
  "name": "default",
  "description": "Plant tag provider",
  "enabled": true,
  "profile": {
    "type": "STANDARD"
  },
  "settings": {
    "historyProvider": "MES_Historian",
    "defaultDeadband": 0.5,
    "deadbandMode": "Absolute",
    "allowBackfill": false
  }
}
`;
const TAGPROV_V2 = TAGPROV_V1.replace(`"defaultDeadband": 0.5`, `"defaultDeadband": 0.05`).replace(`"deadbandMode": "Absolute"`, `"deadbandMode": "Analog"`);
const TAGPROV_WORK = TAGPROV_V2.replace(`"allowBackfill": false`, `"allowBackfill": true,\n    "maxStoreAndForwardRecords": 250000`);

const DB_MES = `{
  "name": "MES_DB",
  "enabled": true,
  "profile": {
    "type": "MSSQL"
  },
  "settings": {
    "connectUrl": "jdbc:sqlserver://sql01.plant.local:1433;databaseName=MES",
    "username": "ignition_svc",
    "validationQuery": "SELECT 1",
    "maxConnections": 16
  }
}
`;
const DB_MES_WORK = DB_MES.replace(`"username": "ignition_svc",`, `"username": "ignition_svc",\n    "password": "Plant#2026!",`);

const DB_MES_DEV = DB_MES.replace("sql01.plant.local", "sql-dev.plant.local").replace(`"maxConnections": 16`, `"maxConnections": 4`);

const OEE_DASH_V1 = viewJson({
  name: "OEE/Dashboard",
  children: [headerChild("OEE — Line Performance", "#1E2A1F")].join(",\n"),
  params: `    "lineId": "L1",\n    "range": "shift"`,
});
const oeeCard = (name: string, metric: string) => `      {
        "meta": {
          "name": "${name}"
        },
        "props": {
          "path": "OEE/Card",
          "params": {
            "metric": "${metric}",
            "lineId": "{view.params.lineId}"
          }
        },
        "type": "ia.display.view"
      }`;
const OEE_DASH_V2 = viewJson({
  name: "OEE/Dashboard",
  children: [headerChild("OEE — Line Performance", "#1E2A1F"), oeeCard("Availability", "availability"), oeeCard("Performance", "performance"), oeeCard("Quality", "quality")].join(",\n"),
  params: `    "lineId": "L1",\n    "range": "shift"`,
});
const OEE_DASH_V3 = OEE_DASH_V2.replace(`"range": "shift"`, `"range": "shift",\n    "shiftSelector": true`);

const OEE_CALC = `# oee.calc - OEE math shared by dashboard + reports


def oee(availability, performance, quality):
    return round(availability * performance * quality, 4)


def fromQuery(ds):
    rows = system.dataset.toPyDataSet(ds)
    return dict((r["line_id"], oee(r["availability"], r["performance"], r["quality"])) for r in rows)
`;

/* ---- Agent worktree content (Claude: alarm banner KPIs · Codex: OEE query tuning) ---- */

const kpiStripRef = bannerRef.replace(`"name": "AlarmBanner"`, `"name": "KpiStrip"`).replace(`"basis": "44px"`, `"basis": "64px"`).replace(`"path": "Alarms/AlarmBanner"`, `"path": "Alarms/KpiStrip"`);
const MAIN_KPI = viewJson({
  name: "MainView",
  children: [headerChild("Plant Overview"), bannerRef, kpiStripRef, dockChild(false, "material/space_dashboard")].join(",\n"),
});
const BANNER_KPI = BANNER_V3.replace(`"height": 44`, `"height": 56`)
  .replace(
    `"meta": {
          "name": "AckButton"
        },`,
    `"meta": {
          "name": "AckButton"
        },
        "propConfig": {
          "props.text": {
            "binding": {
              "config": {
                "expression": "if({view.custom.unackedCount} > 0, 'Acknowledge (' + {view.custom.unackedCount} + ')', 'Acknowledge')"
              },
              "type": "expr"
            }
          }
        },`
  )
  .replace(
    `"type": "ia.input.button"
      }
    ],`,
    `"type": "ia.input.button"
      },
      {
        "meta": {
          "name": "CriticalKpi"
        },
        "position": {
          "basis": "220px"
        },
        "propConfig": {
          "props.params.count": {
            "binding": {
              "config": {
                "path": "[default]Alarms/Plant/CriticalActiveCount"
              },
              "type": "tag"
            }
          }
        },
        "props": {
          "path": "Alarms/KpiCard",
          "params": {
            "label": "Critical",
            "count": 0
          }
        },
        "type": "ia.display.view"
      }
    ],`
  )
  .replace(`"low": "#3E9BFF"\n    }`, `"low": "#3E9BFF"\n    },\n    "kpiRefreshMs": 5000`)
  .replace(`"justify": "space-between"`, `"justify": "space-between",\n      "alignItems": "center",\n      "style": {\n        "classes": "alarm-banner/kpi"\n      }`);
/* main moved on after the agent branched: brighter "low" colour + 52 px banner for the 1080p HMI panels */
const BANNER_MAIN = BANNER_V3.replace(`"low": "#3E9BFF"`, `"low": "#4C8DFF"`).replace(`"height": 44`, `"height": 52`);
const BANNER_RES_BASE = resourceJson("li", "2026-12-07T10:00:00Z");
const BANNER_RES_MAIN = resourceJson("marc", "2026-12-21T10:05:00Z");
const BANNER_RES_KPI = resourceJson("claude-agent", "2026-12-21T09:40:00Z");

const KPI_STRIP = viewJson({
  name: "Alarms/KpiStrip",
  children: [oeeCard("ActiveAlarms", "activeCount"), oeeCard("Unacknowledged", "unackedCount"), oeeCard("Shelved", "shelvedCount")]
    .join(",\n")
    .split(`"path": "OEE/Card"`)
    .join(`"path": "Alarms/KpiCard"`),
  params: `    "area": "Plant",\n    "minPriority": 2`,
});
const NQ_OEE_OPT = NQ_OEE_V2.replace(`FROM oee_shift_summary`, `FROM oee_shift_summary WITH (INDEX(IX_oee_shift_line_start))`).replace(
  `-- OEE/OEE_ByLine`,
  `-- OEE/OEE_ByLine\n-- Tuned: covering index on (line_id, shift_start) — 1.8 s → 90 ms on 30 days of data`
);

const NAV_DOCK = viewJson({ name: "Navigation/Dock", children: dockChild(false), width: 260 });

const GITIGNORE = `# Ignition 8.3 Git Studio - safe defaults
/db/
/logs/
/temp/
/jar-cache/
/config/local/
/config/resources/local/
/git-worktrees/
*.jks
*.pfx
*.key
.uuid
`;

/* ======================================================================== */
/* Mock repository model                                                    */
/* ======================================================================== */

interface MockFile {
  path: string;
  status: string;
  old: string | null;
  new: string | null;
}

interface MockCommit {
  sha: string;
  parents: string[];
  author: string;
  email: string;
  epoch: number;
  subject: string;
  body: string | null;
  files: MockFile[];
}

interface MockWorking {
  path: string;
  status: string;
  staged: boolean;
  head: string | null;
  work: string | null;
  sensitiveReason?: string;
}

interface MockWtResource {
  relativePath: string;
  payloadFile: string;
  status: string;
  live: string | null;
  wt: string | null;
  fileCount: number;
}

interface MockWorktree {
  name: string;
  path: string;
  branch: string | null;
  headSha: string;
  locked: boolean;
  lockReason: string | null;
  prunable: boolean;
  dirtyCount: number;
  resources: MockWtResource[];
  agent?: MockAgentMeta | null;
}

interface MockAgentMeta {
  agentName: string;
  task: string;
  status: string;
  created: number;
  updated: number;
  baseBranch: string | null;
  note: string | null;
  ownerPrincipal?: string | null;
  worktreeId?: string | null;
  baseSha?: string | null;
  leaseExpiresEpochSeconds?: number | null;
  approvedSha?: string | null;
  approvedBy?: string | null;
  approvedEpochSeconds?: number | null;
  approvedBaseSha?: string | null;
}

interface MockStash {
  sha: string;
  message: string;
  epoch: number;
  changes: MockWorking[];
}

interface MockRepo {
  id: string;
  label: string;
  kind: string;
  path: string;
  initialized: boolean;
  hasGitignore: boolean;
  commits: MockCommit[]; // newest first
  branches: Record<string, string>;
  upstreams: Record<string, string>;
  remoteBranches: Record<string, string>;
  tags: Record<string, string>;
  current: string | null;
  detachedSha: string | null;
  worktrees: MockWorktree[];
  changes: MockWorking[];
  stashes: MockStash[];
  remotes: RemoteInfo[];
  merge: MockMerge | null;
}

interface MockConflict {
  path: string;
  base: string | null;
  ours: string | null;
  theirs: string | null;
  merged: string;
  blocks: number;
}

interface MockMerge {
  /** Branch name (or short sha) being merged in. */
  source: string;
  sourceSha: string;
  into: string;
  conflicts: MockConflict[];
  /** Files merged cleanly plus resolutions, committed by /conflicts/complete. */
  files: MockFile[];
  /** Set when the merge came from /agent/worktree/promote. */
  worktreePath: string | null;
  cleanup: boolean;
}

const AUTHORS = {
  ana: { author: "Ana Torres", email: "ana.torres@plant.example" },
  marc: { author: "Marc Oliver", email: "m.oliver@plant.example" },
  li: { author: "Li Wei", email: "li.wei@integrator.example" },
  bot: { author: "Gateway Service", email: "gateway@plant.example" },
  claude: { author: "Claude (agent)", email: "claude-agent@gateway.local" },
  codex: { author: "Codex (agent)", email: "codex-agent@gateway.local" },
};

function mk(
  id: string,
  parents: string[],
  who: keyof typeof AUTHORS,
  ageSec: number,
  subject: string,
  files: MockFile[],
  body: string | null = null
): MockCommit {
  return { sha: fakeSha(id), parents: parents.map((p) => fakeSha(p)), ...AUTHORS[who], epoch: NOW - ageSec, subject, body, files };
}

const add = (path: string, content: string | null): MockFile => ({ path, status: "ADDED", old: null, new: content });
const mod = (path: string, old: string | null, nu: string | null): MockFile => ({ path, status: "MODIFIED", old, new: nu });

function createGatewayRepo(): MockRepo {
  const base = "/usr/local/bin/ignition/data";
  // Oldest first, reversed below
  const oldestFirst: MockCommit[] = [
    mk("c1", [], "ana", 21 * D, "Initial commit: Ignition 8.3 gateway baseline", [
      add(PATHS.mainView, MAIN_V1),
      add(PATHS.mainViewRes, resourceJson("ana", "2026-11-30T08:12:00Z")),
      add(PATHS.mainViewThumb, null),
      add(PATHS.navDock, NAV_DOCK),
      add(PATHS.opcKepware, OPC_V1),
      add(PATHS.tagProvider, TAGPROV_V1),
      add(PATHS.dbMes, DB_MES),
    ], "Baseline export of the production gateway (8.3.6) data directory.\nProjects: SCADA_Main. Core config resources only."),
    mk("c2", ["c1"], "ana", 20 * D, "Add Ignition-safe .gitignore (secrets, db, logs, worktrees)", [add(PATHS.gitignore, GITIGNORE)]),
    mk("c3", ["c2"], "marc", 18 * D, "Perspective: dev-mode MES_DB connection overlay", [add(PATHS.dbMesDev, DB_MES_DEV)]),
    mk("c4", ["c3"], "marc", 16 * D, "Named Query: Alarms/GetActiveAlarms", [add(PATHS.nqAlarms, NQ_ALARMS_V1)]),
    mk("a1", ["c4"], "li", 14 * D, "Alarm banner: flex container + severity colours", [
      add(PATHS.alarmBanner, BANNER_V1),
      add(PATHS.alarmBannerRes, BANNER_RES_BASE),
    ]),
    mk("c5", ["c4"], "ana", 13 * D, "Script library: core.util.formatting", [add(PATHS.formatting, FORMAT_V1)]),
    mk("o1", ["c5"], "marc", 12 * D, "OEE dashboard: availability / performance / quality cards", [
      add(PATHS.oeeDash, OEE_DASH_V1),
      add(PATHS.oeeDashRes, resourceJson("marc", "2026-12-09T14:30:00Z")),
      add(PATHS.nqOee, NQ_OEE_V1),
    ]),
    mk("a2", ["a1"], "li", 11 * D, "Alarm banner: acknowledge button wired to system.alarm", [
      mod(PATHS.alarmBanner, BANNER_V1, BANNER_V2),
      add(PATHS.alarmAck, ACK_V1),
    ]),
    mk("c6", ["c5"], "ana", 10 * D, "Config: OPC UA Kepware endpoint hardening (core)", [
      mod(PATHS.opcKepware, OPC_V1, OPC_V1.replace(`"connectTimeout": 30000`, `"connectTimeout": 15000`)),
    ]),
    mk("o2", ["o1"], "marc", 9 * D, "OEE: Named Query OEE_ByLine performance term + chart binding", [
      mod(PATHS.nqOee, NQ_OEE_V1, NQ_OEE_V2),
      mod(PATHS.oeeDash, OEE_DASH_V1, OEE_DASH_V2),
    ]),
    mk("h1", ["c6"], "ana", 8 * D, "Fix: historian tag provider deadband (0.5 → 0.05 analog)", [mod(PATHS.tagProvider, TAGPROV_V1, TAGPROV_V2)],
      "Compressed history was dropping setpoint changes on PID loops.\nSwitch to analog deadband mode."),
    mk("c7", ["c6", "h1"], "ana", 7 * D, "Merge branch 'hotfix/historian-deadband'", [mod(PATHS.tagProvider, TAGPROV_V1, TAGPROV_V2)]),
    mk("a3", ["a2"], "li", 6 * D, "Alarm banner: shelving support", [
      mod(PATHS.alarmBanner, BANNER_V2, BANNER_V3),
      mod(PATHS.alarmAck, ACK_V1, ACK_V2),
    ]),
    mk("c8", ["c7", "a3"], "marc", 4 * D, "Merge branch 'feature/alarm-banner'", [
      add(PATHS.alarmBanner, BANNER_V3),
      add(PATHS.alarmAck, ACK_V2),
      mod(PATHS.mainView, MAIN_V1, MAIN_V2),
    ], "Brings the alarm banner into MainView. Reviewed on staging gateway."),
    mk("o3", ["o2"], "marc", 2 * D, "OEE: shift selector + oee.calc script module", [
      mod(PATHS.oeeDash, OEE_DASH_V2, OEE_DASH_V3),
      add(PATHS.oeeCalc, OEE_CALC),
    ]),
    mk("c9", ["c8"], "ana", 5 * H, "Perspective: navigation dock icon refresh", [
      mod(PATHS.mainView, MAIN_V2, MAIN_V3),
      mod(PATHS.mainViewRes, resourceJson("ana", "2026-11-30T08:12:00Z"), resourceJson("ana", "2026-12-21T07:40:00Z")),
      mod(PATHS.mainViewThumb, null, null),
    ]),
    mk("c10", ["c9"], "marc", 55 * 60, "AlarmBanner: 52px height + brighter low-priority colour for HMI panels", [
      mod(PATHS.alarmBanner, BANNER_V3, BANNER_MAIN),
      mod(PATHS.alarmBannerRes, BANNER_RES_BASE, BANNER_RES_MAIN),
    ], "Night-shift operators could not read the banner on the Line 3 1080p panels."),
    mk("k1", ["c9"], "claude", 3 * H, "Alarms: KpiStrip view (active / unacknowledged / shelved)", [
      add(PATHS.kpiStrip, KPI_STRIP),
      add(PATHS.kpiStripRes, resourceJson("claude-agent", "2026-12-21T09:02:00Z")),
    ], "Task: Alarm Banner KPI redesign\nAgent: claude"),
    mk("k2", ["k1"], "claude", 2 * H, "Alarms: embed KPI strip in AlarmBanner + MainView", [
      mod(PATHS.alarmBanner, BANNER_V3, BANNER_KPI),
      mod(PATHS.alarmBannerRes, BANNER_RES_BASE, BANNER_RES_KPI),
      mod(PATHS.mainView, MAIN_V3, MAIN_KPI),
    ], "Task: Alarm Banner KPI redesign\nAgent: claude"),
    mk("q1", ["c9"], "codex", 50 * 60, "OEE_ByLine: covering index hint for shift range scans", [mod(PATHS.nqOee, NQ_OEE_V2, NQ_OEE_OPT)],
      "Task: OEE Named Query optimization\nAgent: codex"),
  ];
  const s = (id: string) => fakeSha(id);

  const wtBase = `${base}/git-worktrees`;
  return {
    id: "gateway",
    label: "Gateway Data (8.3)",
    kind: "GATEWAY_DATA",
    path: base,
    initialized: true,
    hasGitignore: true,
    commits: oldestFirst.reverse(),
    branches: {
      main: s("c10"),
      "feature/alarm-banner": s("a3"),
      "feature/oee-dashboard": s("o3"),
      "hotfix/historian-deadband": s("h1"),
      "release/1.2": s("c8"),
      "agent/claude/alarm-banner-kpi": s("k2"),
      "agent/codex/oee-query-opt": s("q1"),
    },
    upstreams: { main: "origin/main", "feature/oee-dashboard": "origin/feature/oee-dashboard" },
    remoteBranches: {
      "origin/main": s("c8"),
      "origin/feature/oee-dashboard": s("o2"),
      "origin/feature/alarm-banner": s("a3"),
    },
    tags: { "v1.1.0": s("c4"), "v1.2.0": s("c8") },
    current: "main",
    detachedSha: null,
    worktrees: [
      {
        name: "claude-alarm-banner-kpi",
        path: `${wtBase}/claude-alarm-banner-kpi`,
        branch: "agent/claude/alarm-banner-kpi",
        headSha: s("k2"),
        locked: false,
        lockReason: null,
        prunable: false,
        dirtyCount: 0,
        agent: {
          agentName: "claude",
          task: "Alarm Banner KPI redesign",
          status: "READY",
          created: NOW - 3 * H - 600,
          updated: NOW - 2 * H,
          baseBranch: "main",
          note: "KPI strip reuses alarms.ack; verified in a Designer preview session. Ready for review.",
        },
        resources: [
          { relativePath: `${PV}/Alarms/AlarmBanner`, payloadFile: "view.json", status: "MODIFIED", live: BANNER_MAIN, wt: BANNER_KPI, fileCount: 2 },
          { relativePath: `${PV}/MainView`, payloadFile: "view.json", status: "MODIFIED", live: MAIN_V3, wt: MAIN_KPI, fileCount: 3 },
          { relativePath: `${PV}/Alarms/KpiStrip`, payloadFile: "view.json", status: "ONLY_IN_WORKTREE", live: null, wt: KPI_STRIP, fileCount: 2 },
          { relativePath: `${SP}/alarms/ack`, payloadFile: "code.py", status: "SAME", live: ACK_V2, wt: ACK_V2, fileCount: 2 },
          { relativePath: `${SP}/core/util/formatting`, payloadFile: "code.py", status: "SAME", live: FORMAT_V1, wt: FORMAT_V1, fileCount: 2 },
          { relativePath: `${NQ}/Alarms/GetActiveAlarms`, payloadFile: "query.sql", status: "SAME", live: NQ_ALARMS_V1, wt: NQ_ALARMS_V1, fileCount: 2 },
        ],
      },
      {
        name: "codex-oee-query-opt",
        path: `${wtBase}/codex-oee-query-opt`,
        branch: "agent/codex/oee-query-opt",
        headSha: s("q1"),
        locked: false,
        lockReason: null,
        prunable: false,
        dirtyCount: 1,
        agent: {
          agentName: "codex",
          task: "OEE Named Query optimization",
          status: "WORKING",
          created: NOW - 70 * 60,
          updated: NOW - 9 * 60,
          baseBranch: "main",
          note: "Benchmarking against 30 days of shift data before marking ready.",
        },
        resources: [
          { relativePath: `${NQ}/OEE/OEE_ByLine`, payloadFile: "query.sql", status: "MODIFIED", live: NQ_OEE_V2, wt: NQ_OEE_OPT, fileCount: 2 },
          { relativePath: `${NQ}/Alarms/GetActiveAlarms`, payloadFile: "query.sql", status: "SAME", live: NQ_ALARMS_V1, wt: NQ_ALARMS_V1, fileCount: 2 },
          { relativePath: `${SP}/oee/calc`, payloadFile: "code.py", status: "SAME", live: OEE_CALC, wt: OEE_CALC, fileCount: 2 },
        ],
      },
      {
        name: "oee-dashboard",
        path: `${wtBase}/oee-dashboard`,
        branch: "feature/oee-dashboard",
        headSha: s("o3"),
        locked: false,
        lockReason: null,
        prunable: false,
        dirtyCount: 2,
        agent: {
          agentName: "human",
          task: "OEE dashboard shift selector",
          status: "WORKING",
          created: NOW - 12 * D,
          updated: NOW - 2 * D,
          baseBranch: "main",
          note: null,
        },
        resources: [
          { relativePath: `${PV}/OEE/Dashboard`, payloadFile: "view.json", status: "ONLY_IN_WORKTREE", live: null, wt: OEE_DASH_V3, fileCount: 3 },
          { relativePath: `${SP}/oee/calc`, payloadFile: "code.py", status: "ONLY_IN_WORKTREE", live: null, wt: OEE_CALC, fileCount: 2 },
          { relativePath: `${NQ}/OEE/OEE_ByLine`, payloadFile: "query.sql", status: "ONLY_IN_WORKTREE", live: null, wt: NQ_OEE_V2, fileCount: 2 },
          { relativePath: `${PV}/MainView`, payloadFile: "view.json", status: "MODIFIED", live: MAIN_V3, wt: MAIN_V1, fileCount: 3 },
          { relativePath: `${PV}/Alarms/AlarmBanner`, payloadFile: "view.json", status: "ONLY_IN_LIVE", live: BANNER_MAIN, wt: null, fileCount: 2 },
          { relativePath: `${SP}/core/util/formatting`, payloadFile: "code.py", status: "SAME", live: FORMAT_V1, wt: FORMAT_V1, fileCount: 2 },
          { relativePath: `${NQ}/Alarms/GetActiveAlarms`, payloadFile: "query.sql", status: "SAME", live: NQ_ALARMS_V1, wt: NQ_ALARMS_V1, fileCount: 2 },
          { relativePath: `${CFG}/core/ignition/tag-provider/default`, payloadFile: "config.json", status: "MODIFIED", live: TAGPROV_V2, wt: TAGPROV_V1, fileCount: 1 },
          { relativePath: `${CFG}/core/ignition/opc-ua-connection/Kepware`, payloadFile: "config.json", status: "SAME", live: OPC_V1, wt: OPC_V1, fileCount: 1 },
        ],
      },
      {
        name: "fat-staging",
        path: `${wtBase}/fat-staging`,
        branch: "release/1.2",
        headSha: s("c8"),
        locked: true,
        lockReason: "FAT in progress on staging gateway",
        prunable: false,
        dirtyCount: 0,
        resources: [
          { relativePath: `${PV}/MainView`, payloadFile: "view.json", status: "MODIFIED", live: MAIN_V3, wt: MAIN_V2, fileCount: 3 },
          { relativePath: `${PV}/Alarms/AlarmBanner`, payloadFile: "view.json", status: "MODIFIED", live: BANNER_MAIN, wt: BANNER_V3, fileCount: 2 },
          { relativePath: `${SP}/alarms/ack`, payloadFile: "code.py", status: "SAME", live: ACK_V2, wt: ACK_V2, fileCount: 2 },
          { relativePath: `${CFG}/dev/ignition/database-connection/MES_DB`, payloadFile: "config.json", status: "SAME", live: DB_MES_DEV, wt: DB_MES_DEV, fileCount: 1 },
        ],
      },
    ],
    changes: [
      { path: PATHS.formatting, status: "MODIFIED", staged: true, head: FORMAT_V1, work: FORMAT_WORK },
      { path: PATHS.nqAlarms, status: "MODIFIED", staged: true, head: NQ_ALARMS_V1, work: NQ_ALARMS_WORK },
      { path: PATHS.mainView, status: "MODIFIED", staged: false, head: MAIN_V3, work: MAIN_WORK },
      { path: PATHS.mainViewRes, status: "MODIFIED", staged: false, head: resourceJson("ana", "2026-12-21T07:40:00Z"), work: resourceJson("ana", "2026-12-21T11:02:00Z") },
      { path: PATHS.mainViewThumb, status: "MODIFIED", staged: false, head: null, work: null },
      { path: PATHS.alarmAck, status: "MODIFIED", staged: false, head: ACK_V2, work: ACK_WORK },
      { path: PATHS.tagProvider, status: "MODIFIED", staged: false, head: TAGPROV_V2, work: TAGPROV_WORK },
      { path: PATHS.nqDowntime, status: "UNTRACKED", staged: false, head: null, work: NQ_DOWNTIME },
      { path: PATHS.nqDowntimeRes, status: "UNTRACKED", staged: false, head: null, work: resourceJson("marc", "2026-12-21T09:15:00Z").replace("view.json", "query.sql").replace(`,\n    "thumbnail.png"`, "") },
      {
        path: PATHS.dbMes,
        status: "MODIFIED",
        staged: false,
        head: DB_MES,
        work: DB_MES_WORK,
        sensitiveReason: "Plaintext database password in connection config",
      },
    ],
    stashes: [
      {
        sha: fakeSha("stash1"),
        message: "On main: WIP alarm colours for night shift palette",
        epoch: NOW - 2 * D,
        changes: [{ path: PATHS.alarmBanner, status: "MODIFIED", staged: false, head: BANNER_MAIN, work: BANNER_MAIN.replace("#E5484D", "#B3261E") }],
      },
      {
        sha: fakeSha("stash2"),
        message: "On feature/oee-dashboard: experiment with trend pens",
        epoch: NOW - 6 * D,
        changes: [],
      },
    ],
    remotes: [
      {
        name: "origin",
        fetchUrl: "https://github.com/acme-plant/ignition-gateway.git",
        pushUrl: "https://github.com/acme-plant/ignition-gateway.git",
        hasStoredCredential: true,
        username: "ignition-bot",
      },
      {
        name: "integrator",
        fetchUrl: "git@gitlab.integrator.example:plants/acme-scada.git",
        pushUrl: "git@gitlab.integrator.example:plants/acme-scada.git",
        hasStoredCredential: false,
        username: null,
      },
    ],
    merge: null,
  };
}

function createUninitRepo(): MockRepo {
  return {
    id: "legacy-hmi",
    label: "Project: LegacyHMI",
    kind: "PROJECT",
    path: "/usr/local/bin/ignition/data/projects/LegacyHMI",
    initialized: false,
    hasGitignore: false,
    commits: [],
    branches: {},
    upstreams: {},
    remoteBranches: {},
    tags: {},
    current: null,
    detachedSha: null,
    worktrees: [],
    changes: [],
    stashes: [],
    remotes: [],
    merge: null,
  };
}

const DESIGNERS: DesignerSessionInfo[] = [
  { sessionId: "ds-7f2a", username: "ana.torres", projectName: "SCADA_Main", remoteAddress: "10.20.4.31" },
  { sessionId: "ds-91c0", username: "li.wei", projectName: "SCADA_Main", remoteAddress: "10.20.9.112" },
];

interface MockWorld {
  repos: MockRepo[];
  designers: DesignerSessionInfo[];
  sshKeys: SshKeyInfo[];
  knownHosts: KnownHostEntry[];
  visualPreviews: Record<string, VisualPreviewCapture[]>;
}

function svgDataUrl(svg: string): string {
  return `data:image/svg+xml;charset=utf-8,${encodeURIComponent(svg.trim())}`;
}

function makeMockBannerPreviews(wtPath: string, headSha: string, baseSha: string): VisualPreviewCapture[] {
  const desktopBeforeSvg = `
<svg xmlns="http://www.w3.org/2000/svg" width="1280" height="220" viewBox="0 0 1280 220">
  <rect width="1280" height="220" fill="#161b20"/>
  <rect x="20" y="20" width="1240" height="52" rx="8" fill="#1e252c" stroke="#2f3942" stroke-width="1"/>
  <circle cx="46" cy="46" r="8" fill="#e5484d"/>
  <text x="66" y="42" fill="#f1f1f1" font-family="Inter,Segoe UI,sans-serif" font-size="14" font-weight="600">Line 1 — Reactor Temperature High</text>
  <text x="66" y="60" fill="#9ba6b2" font-family="Inter,Segoe UI,sans-serif" font-size="11.5">Active alarm banner · 52px compact layout · Severity: Critical</text>
  <rect x="1102" y="31" width="140" height="30" rx="6" fill="#308cda"/>
  <text x="1172" y="51" text-anchor="middle" fill="#ffffff" font-family="Inter,Segoe UI,sans-serif" font-size="12.5" font-weight="600">Acknowledge</text>
  <rect x="20" y="92" width="1240" height="108" rx="8" fill="#1c2228" stroke="#28313a" stroke-width="1"/>
  <text x="40" y="122" fill="#8b97a4" font-family="Inter,Segoe UI,sans-serif" font-size="12" font-weight="600">Severity palette</text>
  <rect x="40" y="138" width="140" height="40" rx="6" fill="#2b1b1d"/>
  <circle cx="60" cy="158" r="6" fill="#e5484d"/>
  <text x="74" y="162" fill="#f3b6b8" font-family="Inter,Segoe UI,sans-serif" font-size="12">Critical (#e5484d)</text>
  <rect x="196" y="138" width="140" height="40" rx="6" fill="#2c2218"/>
  <circle cx="216" cy="158" r="6" fill="#f76b15"/>
  <text x="230" y="162" fill="#f7c8a6" font-family="Inter,Segoe UI,sans-serif" font-size="12">High (#f76b15)</text>
  <rect x="352" y="138" width="150" height="40" rx="6" fill="#2b2618"/>
  <circle cx="372" cy="158" r="6" fill="#ffc53d"/>
  <text x="386" y="162" fill="#f8e1a2" font-family="Inter,Segoe UI,sans-serif" font-size="12">Medium (#ffc53d)</text>
  <rect x="518" y="138" width="140" height="40" rx="6" fill="#1a2533"/>
  <circle cx="538" cy="158" r="6" fill="#4c8dff"/>
  <text x="552" y="162" fill="#b7d2ff" font-family="Inter,Segoe UI,sans-serif" font-size="12">Low (#4c8dff)</text>
</svg>`;

  const desktopAfterSvg = `
<svg xmlns="http://www.w3.org/2000/svg" width="1280" height="220" viewBox="0 0 1280 220">
  <rect width="1280" height="220" fill="#161b20"/>
  <rect x="20" y="18" width="1240" height="62" rx="8" fill="#1f2730" stroke="#33414e" stroke-width="1"/>
  <circle cx="46" cy="49" r="8" fill="#e5484d"/>
  <text x="66" y="44" fill="#f1f1f1" font-family="Inter,Segoe UI,sans-serif" font-size="14" font-weight="600">Line 1 — Reactor Temperature High</text>
  <text x="66" y="63" fill="#9ba6b2" font-family="Inter,Segoe UI,sans-serif" font-size="11.5">Active alarm banner · 56px KPI layout · Auto-refresh 5s</text>
  <rect x="760" y="28" width="210" height="42" rx="6" fill="#271d20" stroke="#e5484d" stroke-opacity="0.45" stroke-width="1"/>
  <text x="776" y="46" fill="#ff9292" font-family="Inter,Segoe UI,sans-serif" font-size="10.5" font-weight="600">Critical active</text>
  <text x="776" y="63" fill="#ffffff" font-family="JetBrains Mono,monospace" font-size="16" font-weight="700">4</text>
  <text x="802" y="61" fill="#c0c0c0" font-family="Inter,Segoe UI,sans-serif" font-size="11">unacked</text>
  <rect x="984" y="33" width="110" height="32" rx="6" fill="#2a333d"/>
  <text x="1039" y="53" text-anchor="middle" fill="#e3e8ee" font-family="Inter,Segoe UI,sans-serif" font-size="12" font-weight="500">Shelve 15m</text>
  <rect x="1104" y="33" width="138" height="32" rx="6" fill="#308cda"/>
  <text x="1173" y="53" text-anchor="middle" fill="#ffffff" font-family="Inter,Segoe UI,sans-serif" font-size="12.5" font-weight="600">Acknowledge (4)</text>
  <rect x="20" y="96" width="1240" height="104" rx="8" fill="#1c2228" stroke="#28313a" stroke-width="1"/>
  <text x="40" y="124" fill="#8b97a4" font-family="Inter,Segoe UI,sans-serif" font-size="12" font-weight="600">Severity palette</text>
  <rect x="40" y="138" width="140" height="40" rx="6" fill="#2b1b1d"/>
  <circle cx="60" cy="158" r="6" fill="#e5484d"/>
  <text x="74" y="162" fill="#f3b6b8" font-family="Inter,Segoe UI,sans-serif" font-size="12">Critical (#e5484d)</text>
  <rect x="196" y="138" width="140" height="40" rx="6" fill="#2c2218"/>
  <circle cx="216" cy="158" r="6" fill="#f76b15"/>
  <text x="230" y="162" fill="#f7c8a6" font-family="Inter,Segoe UI,sans-serif" font-size="12">High (#f76b15)</text>
  <rect x="352" y="138" width="150" height="40" rx="6" fill="#2b2618"/>
  <circle cx="372" cy="158" r="6" fill="#ffc53d"/>
  <text x="386" y="162" fill="#f8e1a2" font-family="Inter,Segoe UI,sans-serif" font-size="12">Medium (#ffc53d)</text>
  <rect x="518" y="138" width="140" height="40" rx="6" fill="#1a2533"/>
  <circle cx="538" cy="158" r="6" fill="#3e9bff"/>
  <text x="552" y="162" fill="#b7d2ff" font-family="Inter,Segoe UI,sans-serif" font-size="12">Low (#3e9bff)</text>
  <rect x="684" y="138" width="220" height="40" rx="6" fill="#1d2b24" stroke="#71d7ac" stroke-opacity="0.35"/>
  <text x="702" y="162" fill="#71d7ac" font-family="Inter,Segoe UI,sans-serif" font-size="12">Tag binding · CriticalActiveCount</text>
</svg>`;

  const desktopDiffSvg = `
<svg xmlns="http://www.w3.org/2000/svg" width="1280" height="220" viewBox="0 0 1280 220">
  <rect width="1280" height="220" fill="#111519"/>
  <rect x="20" y="18" width="1240" height="62" rx="8" fill="#1c2228" opacity="0.5"/>
  <rect x="20" y="96" width="1240" height="104" rx="8" fill="#1c2228" opacity="0.35"/>
  <rect x="758" y="26" width="214" height="46" rx="6" fill="#e5484d" fill-opacity="0.55" stroke="#ff6b72" stroke-width="1.5"/>
  <rect x="982" y="31" width="114" height="36" rx="6" fill="#e5484d" fill-opacity="0.48" stroke="#ff6b72" stroke-width="1"/>
  <rect x="1102" y="31" width="142" height="36" rx="6" fill="#e5484d" fill-opacity="0.32" stroke="#ff6b72" stroke-width="1"/>
  <rect x="62" y="51" width="320" height="16" rx="3" fill="#e5484d" fill-opacity="0.42"/>
  <rect x="518" y="138" width="140" height="40" rx="6" fill="#e5484d" fill-opacity="0.28"/>
  <rect x="684" y="138" width="220" height="40" rx="6" fill="#e5484d" fill-opacity="0.58" stroke="#ff6b72" stroke-width="1.5"/>
</svg>`;

  const mobileBeforeSvg = `
<svg xmlns="http://www.w3.org/2000/svg" width="390" height="240" viewBox="0 0 390 240">
  <rect width="390" height="240" fill="#161b20"/>
  <rect x="16" y="18" width="358" height="204" rx="10" fill="#1e252c" stroke="#2f3942" stroke-width="1"/>
  <circle cx="38" cy="46" r="7" fill="#e5484d"/>
  <text x="54" y="50" fill="#f1f1f1" font-family="Inter,Segoe UI,sans-serif" font-size="13.5" font-weight="600">Reactor Temp High</text>
  <text x="30" y="76" fill="#9ba6b2" font-family="Inter,Segoe UI,sans-serif" font-size="11.5">Line 1 · Compact 52px alarm banner</text>
  <rect x="30" y="160" width="330" height="40" rx="6" fill="#308cda"/>
  <text x="195" y="185" text-anchor="middle" fill="#ffffff" font-family="Inter,Segoe UI,sans-serif" font-size="13" font-weight="600">Acknowledge</text>
</svg>`;

  const mobileAfterSvg = `
<svg xmlns="http://www.w3.org/2000/svg" width="390" height="240" viewBox="0 0 390 240">
  <rect width="390" height="240" fill="#161b20"/>
  <rect x="16" y="18" width="358" height="204" rx="10" fill="#1f2730" stroke="#33414e" stroke-width="1"/>
  <circle cx="38" cy="46" r="7" fill="#e5484d"/>
  <text x="54" y="50" fill="#f1f1f1" font-family="Inter,Segoe UI,sans-serif" font-size="13.5" font-weight="600">Reactor Temp High</text>
  <rect x="30" y="68" width="330" height="62" rx="6" fill="#271d20" stroke="#e5484d" stroke-opacity="0.45"/>
  <text x="46" y="90" fill="#ff9292" font-family="Inter,Segoe UI,sans-serif" font-size="11" font-weight="600">Critical active</text>
  <text x="46" y="114" fill="#ffffff" font-family="JetBrains Mono,monospace" font-size="20" font-weight="700">4</text>
  <text x="72" y="112" fill="#c0c0c0" font-family="Inter,Segoe UI,sans-serif" font-size="11.5">unacknowledged alarms</text>
  <rect x="30" y="156" width="128" height="40" rx="6" fill="#2a333d"/>
  <text x="94" y="181" text-anchor="middle" fill="#e3e8ee" font-family="Inter,Segoe UI,sans-serif" font-size="12.5" font-weight="500">Shelve 15m</text>
  <rect x="168" y="156" width="192" height="40" rx="6" fill="#308cda"/>
  <text x="264" y="181" text-anchor="middle" fill="#ffffff" font-family="Inter,Segoe UI,sans-serif" font-size="13" font-weight="600">Acknowledge (4)</text>
</svg>`;

  const mobileDiffSvg = `
<svg xmlns="http://www.w3.org/2000/svg" width="390" height="240" viewBox="0 0 390 240">
  <rect width="390" height="240" fill="#111519"/>
  <rect x="16" y="18" width="358" height="204" rx="10" fill="#1c2228" opacity="0.4"/>
  <rect x="30" y="68" width="330" height="62" rx="6" fill="#e5484d" fill-opacity="0.58" stroke="#ff6b72" stroke-width="1.5"/>
  <rect x="30" y="156" width="128" height="40" rx="6" fill="#e5484d" fill-opacity="0.48" stroke="#ff6b72" stroke-width="1"/>
  <rect x="168" y="156" width="192" height="40" rx="6" fill="#e5484d" fill-opacity="0.32" stroke="#ff6b72" stroke-width="1"/>
</svg>`;

  const viewPath = "Alarms/AlarmBanner";
  const resourcePath = `${PV}/Alarms/AlarmBanner/view.json`;

  return [
    {
      id: "cap-banner-desktop",
      viewPath,
      resourcePath,
      viewport: "desktop",
      headSha,
      baseSha,
      stale: false,
      renderer: "Chromium 131 (headless)",
      capturedEpochSeconds: NOW - 18 * 60,
      capturedBy: "claude-agent",
      hasBeforePng: true,
      hasAfterPng: true,
      hasDiffPng: true,
      beforeMetrics: {
        width: 1280,
        height: 220,
        consoleErrors: 0,
        qualityWarnings: 0,
        horizontalOverflowPx: 0,
        pixelDiffPercent: 0,
        renderTimeMs: 142,
      },
      afterMetrics: {
        width: 1280,
        height: 220,
        consoleErrors: 0,
        qualityWarnings: 0,
        horizontalOverflowPx: 0,
        pixelDiffPercent: 14.6,
        renderTimeMs: 128,
      },
      consoleErrorSamples: [],
      note: `Captured for ${wtPath.split("/").pop()} — CriticalKpi card and Acknowledge count badge aligned cleanly.`,
      beforeImageUrl: svgDataUrl(desktopBeforeSvg),
      afterImageUrl: svgDataUrl(desktopAfterSvg),
      diffImageUrl: svgDataUrl(desktopDiffSvg),
    },
    {
      id: "cap-banner-mobile",
      viewPath,
      resourcePath,
      viewport: "mobile",
      headSha,
      baseSha,
      stale: false,
      renderer: "Chromium 131 (headless)",
      capturedEpochSeconds: NOW - 17 * 60,
      capturedBy: "claude-agent",
      hasBeforePng: true,
      hasAfterPng: true,
      hasDiffPng: true,
      beforeMetrics: {
        width: 390,
        height: 240,
        consoleErrors: 0,
        qualityWarnings: 0,
        horizontalOverflowPx: 0,
        pixelDiffPercent: 0,
        renderTimeMs: 109,
      },
      afterMetrics: {
        width: 390,
        height: 240,
        consoleErrors: 0,
        qualityWarnings: 1,
        horizontalOverflowPx: 0,
        pixelDiffPercent: 21.4,
        renderTimeMs: 114,
      },
      consoleErrorSamples: [],
      note: "Mobile check passed with zero horizontal overflow; 1 minor quality warning on simulated tag binding.",
      beforeImageUrl: svgDataUrl(mobileBeforeSvg),
      afterImageUrl: svgDataUrl(mobileAfterSvg),
      diffImageUrl: svgDataUrl(mobileDiffSvg),
    },
  ];
}

const B64 = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";

/** Deterministic base64-looking text (mock key material, not a real key). */
function fakeB64(seed: string, len: number): string {
  let out = "";
  let i = 0;
  while (out.length < len) {
    const hex = fakeSha(`${seed}:${i++}`);
    for (let j = 0; j + 1 < hex.length && out.length < len; j += 2) out += B64[parseInt(hex.slice(j, j + 2), 16) % 64];
  }
  return out;
}

function mockSshKey(id: string, label: string, algorithm: string, hasPassphrase: boolean, created: number): SshKeyInfo {
  const slug = label.toLowerCase().replace(/[^a-z0-9]+/g, "-").replace(/^-|-$/g, "");
  const prefix = algorithm === "rsa-4096" ? "ssh-rsa AAAAB3NzaC1yc2EAAAADAQABAAACAQ" : "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAI";
  return {
    id,
    label,
    algorithm,
    fingerprint: `SHA256:${fakeB64(`fp-${id}`, 43)}`,
    publicKey: `${prefix}${fakeB64(`pk-${id}`, algorithm === "rsa-4096" ? 120 : 43)} ${slug}@plant-gw-01`,
    hasPassphrase,
    createdEpochSeconds: created,
  };
}

const SSH_KEYS: SshKeyInfo[] = [
  mockSshKey("key-plant-gitlab", "Plant GitLab Ed25519", "ed25519", true, NOW - 34 * D),
  mockSshKey("key-github-ci", "GitHub CI Key", "ed25519", false, NOW - 9 * D),
];

const KNOWN_HOSTS: KnownHostEntry[] = [
  { host: "gitlab.plant.example.com", keyType: "ssh-ed25519", fingerprint: "SHA256:tQ8kLp2vN9ZyH3cWfP7aLr8uBd4EoJ5sNtG6hXiYvB" },
];

function createWorld(): MockWorld {
  const gw = createGatewayRepo();
  const visualPreviews: Record<string, VisualPreviewCapture[]> = {};
  const bannerWt = gw.worktrees.find((w) => w.name === "claude-alarm-banner-kpi");
  if (bannerWt) {
    visualPreviews[`${gw.id}::${bannerWt.path}`] = makeMockBannerPreviews(
      bannerWt.path,
      bannerWt.headSha,
      gw.branches.main || headSha(gw)
    );
  }
  return {
    repos: [gw, createUninitRepo()],
    designers: clone(DESIGNERS),
    sshKeys: clone(SSH_KEYS),
    knownHosts: clone(KNOWN_HOSTS),
    visualPreviews,
  };
}

let world: MockWorld = createWorld();

/* ======================================================================== */
/* Derived views                                                            */
/* ======================================================================== */

function headSha(r: MockRepo): string {
  return r.current ? r.branches[r.current] || "" : r.detachedSha || "";
}

function findCommit(r: MockRepo, shaOrRef: string): MockCommit | undefined {
  const sha = r.branches[shaOrRef] || r.remoteBranches[shaOrRef] || r.tags[shaOrRef] || shaOrRef;
  return r.commits.find((c) => c.sha === sha || c.sha.startsWith(sha));
}

function reachable(r: MockRepo, start: string | undefined): Set<string> {
  const out = new Set<string>();
  if (!start) return out;
  const bySha = new Map(r.commits.map((c) => [c.sha, c]));
  const stack = [start];
  while (stack.length) {
    const s = stack.pop() as string;
    if (out.has(s)) continue;
    out.add(s);
    bySha.get(s)?.parents.forEach((p) => stack.push(p));
  }
  return out;
}

function aheadBehind(r: MockRepo, local: string): { ahead: number; behind: number } {
  const up = r.upstreams[local];
  if (!up || !r.remoteBranches[up]) return { ahead: 0, behind: 0 };
  const a = reachable(r, r.branches[local]);
  const b = reachable(r, r.remoteBranches[up]);
  let ahead = 0;
  let behind = 0;
  a.forEach((s) => !b.has(s) && ahead++);
  b.forEach((s) => !a.has(s) && behind++);
  return { ahead, behind };
}

function toFileChange(w: { path: string; status: string; staged: boolean; sensitiveReason?: string }): FileChange {
  const meta = classify(w.path);
  return {
    path: w.path,
    oldPath: null,
    status: w.status,
    staged: w.staged,
    metadataOnly: isMetadata(w.path),
    sensitive: !!w.sensitiveReason,
    sensitiveReason: w.sensitiveReason || null,
    resourceKey: meta.key,
    resourceCategory: meta.category,
    resourceDisplayName: meta.displayName,
    scope: meta.scope,
  };
}

function toGroups(files: FileChange[]): ResourceGroup[] {
  const map = new Map<string, ResourceGroup>();
  files.forEach((f) => {
    let g = map.get(f.resourceKey);
    if (!g) {
      g = {
        key: f.resourceKey,
        category: f.resourceCategory,
        displayName: f.resourceDisplayName,
        scope: f.scope,
        totalFiles: 0,
        payloadFiles: 0,
        metadataOnly: true,
        hasSensitive: false,
        hasStaged: false,
        hasUnstaged: false,
        files: [],
      };
      map.set(f.resourceKey, g);
    }
    g.files.push(f);
    g.totalFiles++;
    if (!f.metadataOnly) {
      g.payloadFiles++;
      g.metadataOnly = false;
    }
    if (f.sensitive) g.hasSensitive = true;
    if (f.staged) g.hasStaged = true;
    else g.hasUnstaged = true;
  });
  return Array.from(map.values());
}

function summary(r: MockRepo): RepoSummary {
  const ab = r.current ? aheadBehind(r, r.current) : { ahead: 0, behind: 0 };
  return {
    id: r.id,
    label: r.label,
    kind: r.kind,
    path: r.path,
    initialized: r.initialized,
    branch: r.current || (r.detachedSha ? r.detachedSha.slice(0, 7) : "main"),
    headSha: headSha(r),
    detachedHead: !r.current && !!r.detachedSha,
    stagedCount: r.changes.filter((c) => c.staged).length,
    unstagedCount: r.changes.filter((c) => !c.staged && c.status !== "UNTRACKED").length,
    untrackedCount: r.changes.filter((c) => c.status === "UNTRACKED").length,
    ahead: ab.ahead,
    behind: ab.behind,
    worktreeCount: r.initialized ? r.worktrees.length + 1 : 0,
    hasGitignore: r.hasGitignore,
    hasSensitiveTracked: false,
  };
}

function worktreeInfos(r: MockRepo): WorktreeInfo[] {
  const head = headSha(r);
  const main: WorktreeInfo = {
    name: "main (live)",
    path: r.path,
    branch: r.current || "",
    headSha: head,
    shortSha: head.slice(0, 7),
    main: true,
    detached: !r.current,
    locked: false,
    lockReason: null,
    prunable: false,
    dirtyCount: r.changes.length,
  };
  return [
    main,
    ...r.worktrees.map((w) => ({
      name: w.name,
      path: w.path,
      branch: w.branch || "",
      headSha: w.headSha,
      shortSha: w.headSha.slice(0, 7),
      main: false,
      detached: !w.branch,
      locked: w.locked,
      lockReason: w.lockReason,
      prunable: w.prunable,
      dirtyCount: w.dirtyCount,
    })),
  ];
}

function toResInfo(res: MockWtResource): WorktreeResourceInfo {
  const meta = classify(`${res.relativePath}/${res.payloadFile}`);
  return {
    key: meta.key,
    category: meta.category,
    displayName: meta.displayName,
    scope: meta.scope,
    relativePath: res.relativePath,
    fileCount: res.fileCount,
    liveComparison: res.status,
  };
}

function agentInfo(r: MockRepo, w: MockWorktree): AgentWorktreeInfo {
  const info = worktreeInfos(r).find((x) => x.path === w.path) as WorktreeInfo;
  const base = w.agent?.baseBranch || r.current || "";
  const baseSet = reachable(r, r.branches[base] || headSha(r));
  let ahead = 0;
  reachable(r, w.branch ? r.branches[w.branch] : w.headSha).forEach((sha) => !baseSet.has(sha) && ahead++);
  const changed = w.resources.filter((res) => res.status !== "SAME");
  return {
    worktree: info,
    meta: w.agent
      ? {
          agentName: w.agent.agentName,
          task: w.agent.task,
          status: w.agent.status,
          createdEpochSeconds: w.agent.created,
          updatedEpochSeconds: w.agent.updated,
          baseBranch: w.agent.baseBranch,
          note: w.agent.note,
          ownerPrincipal: w.agent.ownerPrincipal ?? `${w.agent.agentName}-agent`,
          worktreeId: w.agent.worktreeId ?? `wt-${w.name}`,
          baseSha: w.agent.baseSha ?? null,
          leaseExpiresEpochSeconds: w.agent.leaseExpiresEpochSeconds ?? NOW + 7200,
          approvedSha: w.agent.approvedSha ?? null,
          approvedBy: w.agent.approvedBy ?? null,
          approvedEpochSeconds: w.agent.approvedEpochSeconds ?? null,
          approvedBaseSha: w.agent.approvedBaseSha ?? null,
        }
      : null,
    aheadOfBase: ahead,
    changedResources: changed.map(toResInfo),
    hasConflictsWithLive: changed.some((res) => r.changes.some((c) => c.path === `${res.relativePath}/${res.payloadFile}`)),
  };
}

function slugify(text: string): string {
  return text.toLowerCase().replace(/[^a-z0-9]+/g, "-").replace(/^-+|-+$/g, "").split("-").slice(0, 5).join("-") || "task";
}

/** Copies every changed worktree resource into the live working tree (as uncommitted changes). */
function importResources(r: MockRepo, w: MockWorktree, only?: MockWtResource[]): number {
  const list = only || w.resources.filter((res) => res.status === "MODIFIED" || res.status === "ONLY_IN_WORKTREE");
  list.forEach((res) => {
    const livePath = `${res.relativePath}/${res.payloadFile}`;
    const existing = r.changes.find((c) => c.path === livePath);
    if (existing) existing.work = res.wt;
    else r.changes.push({ path: livePath, status: res.live === null ? "UNTRACKED" : "MODIFIED", staged: false, head: res.live, work: res.wt });
    res.live = res.wt;
    res.status = "SAME";
  });
  return list.length;
}

function refsFor(r: MockRepo, sha: string): RefBadge[] {
  const refs: RefBadge[] = [];
  const badge = (name: string, type: string, worktreePath: string | null = null, locked = false): RefBadge => ({
    name,
    type,
    worktreePath,
    locked,
  });
  if (headSha(r) === sha) refs.push(badge("HEAD", "HEAD"));
  Object.entries(r.branches).forEach(([n, s]) => s === sha && refs.push(badge(n, "LOCAL_BRANCH")));
  Object.entries(r.remoteBranches).forEach(([n, s]) => s === sha && refs.push(badge(n, "REMOTE_BRANCH")));
  Object.entries(r.tags).forEach(([n, s]) => s === sha && refs.push(badge(n, "TAG")));
  r.worktrees.forEach((w) => {
    const wtSha = w.branch ? r.branches[w.branch] : w.headSha;
    if (wtSha === sha) refs.push(badge(w.name, "WORKTREE", w.path, w.locked));
  });
  return refs;
}

function commitInfo(r: MockRepo, c: MockCommit): CommitInfo {
  return {
    sha: c.sha,
    shortSha: c.sha.slice(0, 7),
    parentShas: c.parents,
    authorName: c.author,
    authorEmail: c.email,
    authorEpochSeconds: c.epoch,
    subject: c.subject,
    body: c.body,
    refs: refsFor(r, c.sha),
  };
}

/* ---- Graph layout: TypeScript port of CommitGraphLayoutEngine.java ---- */

interface LaneSlot {
  sha: string;
  color: number;
}
const PALETTE = 8;

function layoutGraph(r: MockRepo, commits: MockCommit[]): { rows: GraphRow[]; maxLanes: number } {
  const head = headSha(r);
  const visible = new Set(commits.map((c) => c.sha));
  let active: (LaneSlot | null)[] = [];
  const rows: GraphRow[] = [];
  let nextColor = 0;
  let maxLanes = 1;

  const firstEmptyOrAppend = (list: (LaneSlot | null)[]) => {
    const i = list.findIndex((s) => s === null);
    return i >= 0 ? i : list.length;
  };
  const setOrAppend = (list: (LaneSlot | null)[], idx: number, slot: LaneSlot) => {
    while (list.length < idx) list.push(null);
    if (idx < list.length) list[idx] = slot;
    else list.push(slot);
  };
  const indexOfSha = (list: (LaneSlot | null)[], sha: string, exclude: number) =>
    list.findIndex((s, i) => i !== exclude && s !== null && s.sha === sha);

  for (const c of commits) {
    const parents = c.parents.filter((p) => visible.has(p));
    const edgesAbove: GraphEdge[] = [];
    const matching: number[] = [];
    active.forEach((s, i) => s && s.sha === c.sha && matching.push(i));

    let lane: number;
    let color: number;
    if (matching.length === 0) {
      lane = firstEmptyOrAppend(active);
      color = nextColor++ % PALETTE;
      setOrAppend(active, lane, { sha: c.sha, color });
    } else {
      lane = matching[0];
      color = (active[lane] as LaneSlot).color;
    }

    active.forEach((s, i) => {
      if (!s) return;
      if (i === lane) {
        if (matching.length > 0) edgesAbove.push({ fromLane: i, toLane: lane, colorIndex: s.color, merge: false, type: "PASS" });
      } else if (s.sha === c.sha) {
        edgesAbove.push({ fromLane: i, toLane: lane, colorIndex: s.color, merge: true, type: "MERGE" });
      } else {
        edgesAbove.push({ fromLane: i, toLane: i, colorIndex: s.color, merge: false, type: "PASS" });
      }
    });

    for (let k = matching.length - 1; k >= 1; k--) active[matching[k]] = null;

    const next = [...active];
    const edgesBelow: GraphEdge[] = [];
    active.forEach((s, i) => {
      if (s && i !== lane) edgesBelow.push({ fromLane: i, toLane: i, colorIndex: s.color, merge: false, type: "PASS" });
    });

    if (parents.length === 0) {
      next[lane] = null;
    } else {
      const first = parents[0];
      const existingFirst = indexOfSha(next, first, lane);
      if (existingFirst >= 0 && existingFirst < lane) {
        edgesBelow.push({ fromLane: lane, toLane: existingFirst, colorIndex: color, merge: false, type: "BRANCH" });
        next[lane] = null;
      } else {
        next[lane] = { sha: first, color };
        edgesBelow.push({ fromLane: lane, toLane: lane, colorIndex: color, merge: false, type: "PASS" });
      }
      for (let p = 1; p < parents.length; p++) {
        const ps = parents[p];
        const existing = indexOfSha(next, ps, -1);
        if (existing >= 0) {
          edgesBelow.push({ fromLane: lane, toLane: existing, colorIndex: (next[existing] as LaneSlot).color, merge: true, type: "MERGE" });
        } else {
          const nl = firstEmptyOrAppend(next);
          const nc = nextColor++ % PALETTE;
          setOrAppend(next, nl, { sha: ps, color: nc });
          edgesBelow.push({ fromLane: lane, toLane: nl, colorIndex: nc, merge: true, type: "MERGE" });
        }
      }
    }
    while (next.length && next[next.length - 1] === null) next.pop();

    const laneCount = Math.max(active.length, next.length, lane + 1);
    maxLanes = Math.max(maxLanes, laneCount);
    rows.push({
      commit: commitInfo(r, c),
      lane,
      colorIndex: color,
      laneCount,
      head: c.sha === head,
      mergeCommit: c.parents.length > 1,
      edgesAbove,
      edgesBelow,
    });
    active = next;
  }
  return { rows, maxLanes };
}

/* ======================================================================== */
/* Response helpers                                                         */
/* ======================================================================== */

function ok(message: string, extra: Partial<ActionResponse> = {}): ActionResponse {
  return { ok: true, message, code: "OK", detail: null, rescanned: false, activeDesigners: null, blockedPaths: null, ...extra };
}

function fail(message: string, detail: string | null = null): ActionResponse {
  return { ok: false, message, code: "ERROR", detail, rescanned: false, activeDesigners: null, blockedPaths: null };
}

function designerGuard(force: boolean, what: string): ActionResponse | null {
  if (force || world.designers.length === 0) return null;
  return {
    ok: false,
    code: "WARNING_DESIGNERS_CONNECTED",
    message: `${world.designers.length} Designer session(s) are connected to this Gateway.`,
    detail: `${what} rewrites live project/config files. Unsaved Designer edits on the same resources may be overwritten or conflict after the rescan.`,
    rescanned: false,
    activeDesigners: clone(world.designers),
    blockedPaths: null,
  };
}

function repoOf(id: unknown): MockRepo {
  const r = world.repos.find((x) => x.id === id);
  if (!r) throw new Error(`Unknown repository '${String(id)}'`);
  return r;
}

function newCommit(r: MockRepo, subject: string, body: string | null, files: MockFile[], parents?: string[]): MockCommit {
  const c: MockCommit = {
    sha: newSha(subject),
    parents: parents || (headSha(r) ? [headSha(r)] : []),
    author: "Demo Admin",
    email: "admin@gateway.local",
    epoch: Math.floor(Date.now() / 1000),
    subject,
    body,
    files,
  };
  r.commits.unshift(c);
  if (r.current) r.branches[r.current] = c.sha;
  else r.detachedSha = c.sha;
  return c;
}

/* ======================================================================== */
/* v0.3: three-way merge, semantic diff, PR links                           */
/* ======================================================================== */

/** Minimal diff3: anchors on base lines kept by both sides, conflicts where both sides changed. */
function merge3(base: string, ours: string, theirs: string, theirsLabel: string): { text: string; blocks: number } {
  const b = base.split("\n");
  const o = ours.split("\n");
  const t = theirs.split("\n");
  const mapOf = (other: string[]) => {
    const m = new Map<number, number>();
    diffLines(b, other).forEach((l) => l.kind === "CONTEXT" && l.o !== null && l.n !== null && m.set(l.o - 1, l.n - 1));
    return m;
  };
  const mo = mapOf(o);
  const mt = mapOf(t);
  const out: string[] = [];
  let blocks = 0;
  let bi = 0;
  let oi = 0;
  let ti = 0;
  const same = (x: string[], y: string[]) => x.length === y.length && x.every((v, i) => v === y[i]);
  const flush = (bEnd: number, oEnd: number, tEnd: number) => {
    const bc = b.slice(bi, bEnd);
    const oc = o.slice(oi, oEnd);
    const tc = t.slice(ti, tEnd);
    if (same(oc, bc)) out.push(...tc);
    else if (same(tc, bc) || same(oc, tc)) out.push(...oc);
    else {
      blocks++;
      out.push("<<<<<<< HEAD", ...oc, "=======", ...tc, `>>>>>>> ${theirsLabel}`);
    }
  };
  for (let k = 0; k < b.length; k++) {
    const ok2 = mo.get(k); // index in ours
    const tk = mt.get(k);
    if (ok2 === undefined || tk === undefined || ok2 < oi || tk < ti) continue;
    flush(k, ok2, tk);
    out.push(b[k]);
    bi = k + 1;
    oi = ok2 + 1;
    ti = tk + 1;
  }
  flush(b.length, o.length, t.length);
  return { text: out.join("\n"), blocks };
}

/** Content of `path` as of commit `sha`: newest commit touching it among the ancestors. */
function fileAt(r: MockRepo, sha: string, path: string): string | null {
  const anc = reachable(r, sha);
  const touching = r.commits.filter((c) => anc.has(c.sha) && c.files.some((f) => f.path === path));
  if (touching.length === 0) return null;
  const newest = touching.reduce((a, b) => (b.epoch > a.epoch ? b : a));
  const f = newest.files.find((x) => x.path === path) as MockFile;
  return f.status === "DELETED" ? null : f.new;
}

/** Nearest common ancestor (BFS from `a` over reachable(b)). */
function mergeBase(r: MockRepo, a: string, b: string): string | null {
  const rb = reachable(r, b);
  const queue = [a];
  const seen = new Set<string>();
  while (queue.length) {
    const sha = queue.shift() as string;
    if (seen.has(sha)) continue;
    seen.add(sha);
    if (rb.has(sha)) return sha;
    findCommit(r, sha)?.parents.forEach((p) => queue.push(p));
  }
  return null;
}

/**
 * Three-way merges `sourceSha` into HEAD. Returns cleanly merged files and conflicts for every
 * path both sides changed since the merge base.
 */
function threeWay(r: MockRepo, sourceSha: string, label: string): { files: MockFile[]; conflicts: MockConflict[] } {
  const head = headSha(r);
  const baseSha = mergeBase(r, head, sourceSha);
  const changedSince = (tip: string) => {
    const baseSet = baseSha ? reachable(r, baseSha) : new Set<string>();
    const paths = new Set<string>();
    reachable(r, tip).forEach((sha) => {
      if (!baseSet.has(sha)) findCommit(r, sha)?.files.forEach((f) => paths.add(f.path));
    });
    return paths;
  };
  const ours = changedSince(head);
  const theirs = changedSince(sourceSha);
  const files: MockFile[] = [];
  const conflicts: MockConflict[] = [];
  theirs.forEach((path) => {
    const baseC = baseSha ? fileAt(r, baseSha, path) : null;
    const theirsC = fileAt(r, sourceSha, path);
    const oursC = fileAt(r, head, path);
    if (!ours.has(path) || oursC === theirsC) {
      if (theirsC !== oursC) files.push({ path, status: oursC === null ? "ADDED" : "MODIFIED", old: oursC, new: theirsC });
      return;
    }
    if (baseC !== null && oursC !== null && theirsC !== null) {
      const m = merge3(baseC, oursC, theirsC, label);
      if (m.blocks === 0) {
        files.push({ path, status: "MODIFIED", old: oursC, new: m.text });
        return;
      }
      conflicts.push({ path, base: baseC, ours: oursC, theirs: theirsC, merged: m.text, blocks: m.blocks });
      return;
    }
    const merged = ["<<<<<<< HEAD", oursC ?? "", "=======", theirsC ?? "", `>>>>>>> ${label}`].join("\n");
    conflicts.push({ path, base: baseC, ours: oursC, theirs: theirsC, merged, blocks: 1 });
  });
  return { files, conflicts };
}

function conflictResponse(r: MockRepo, label: string): ActionResponse {
  const m = r.merge as MockMerge;
  const n = m.conflicts.length;
  return {
    ok: false,
    code: "MERGE_CONFLICT",
    message: `Merging '${label}' stopped on ${n} conflicting file${n === 1 ? "" : "s"}`,
    detail: "Clean changes were applied. Resolve the conflicts in Git Studio, then Complete Merge (or Abort).",
    rescanned: true,
    activeDesigners: null,
    blockedPaths: m.conflicts.map((c) => c.path),
  };
}

function toConflictFile(c: MockConflict): ConflictFile {
  const meta = classify(c.path);
  const isRes = c.path.endsWith("resource.json");
  return {
    path: c.path,
    resourceCategory: meta.category,
    resourceDisplayName: isRes ? `${meta.displayName} (resource.json)` : meta.displayName,
    baseContent: c.base,
    oursContent: c.ours,
    theirsContent: c.theirs,
    mergedContent: c.merged,
    conflictBlockCount: c.blocks,
  };
}

/** Resolves the two sides the /diff and /diff/semantic routes compare. */
function diffSides(r: MockRepo, q: Params): { path: string; old: string | null; nu: string | null; oldLabel: string; newLabel: string } {
  const p = String(q.path || "");
  if (q.worktreePath) {
    const wt = r.worktrees.find((w) => w.path === q.worktreePath);
    const res = wt?.resources.find((x) => x.relativePath === p);
    if (!wt || !res) throw new Error("Resource not found in worktree");
    return { path: `${res.relativePath}/${res.payloadFile}`, old: res.live, nu: res.wt, oldLabel: "Live Gateway", newLabel: `worktree:${wt.name}` };
  }
  if (q.commitSha) {
    const c = findCommit(r, String(q.commitSha));
    const f = c?.files.find((x) => x.path === p);
    if (!c || !f) throw new Error("File not found in commit");
    return { path: p, old: f.old, nu: f.new, oldLabel: c.parents[0] ? c.parents[0].slice(0, 7) : "/dev/null", newLabel: c.sha.slice(0, 7) };
  }
  const staged = String(q.staged) === "true";
  const w = r.changes.find((x) => x.path === p);
  if (!w) throw new Error(`No changes for ${p}`);
  return staged
    ? { path: p, old: w.head, nu: w.work, oldLabel: "HEAD", newLabel: "Index" }
    : { path: p, old: w.head, nu: w.work, oldLabel: w.status === "UNTRACKED" ? "/dev/null" : "Index", newLabel: "Working Tree" };
}

type Json = null | boolean | number | string | Json[] | { [k: string]: Json };

function isObj(v: unknown): v is { [k: string]: Json } {
  return !!v && typeof v === "object" && !Array.isArray(v);
}

function fmtVal(v: Json | undefined): string | null {
  if (v === undefined) return null;
  const s = typeof v === "string" ? v : JSON.stringify(v);
  return s.length > 90 ? `${s.slice(0, 87)}…` : s;
}

/** Flattens an object to dotted leaf paths (arrays are leaves; `skip` keys are ignored at the top level). */
function flatten(v: Json | undefined, prefix: string, out: Map<string, Json>, skip: string[] = []): Map<string, Json> {
  if (isObj(v)) {
    Object.keys(v).forEach((k) => {
      if (!prefix && skip.includes(k)) return;
      flatten(v[k], prefix ? `${prefix}.${k}` : k, out);
    });
  } else if (v !== undefined && prefix) {
    out.set(prefix, v);
  }
  return out;
}

function bindingLabel(b: Json | undefined): string | null {
  if (!isObj(b)) return null;
  const cfg = isObj(b.config) ? b.config : {};
  const detail = (cfg.expression ?? cfg.path ?? cfg.tagPath ?? cfg.queryPath ?? "") as Json;
  return `${String(b.type ?? "binding")}: ${fmtVal(detail) ?? ""}`.trim();
}

function compareFlat(target: string, a: Map<string, Json>, b: Map<string, Json>, out: SemanticChange[]): void {
  const keys = Array.from(new Set([...a.keys(), ...b.keys()])).sort();
  keys.forEach((k) => {
    const ov = a.get(k);
    const nv = b.get(k);
    if (JSON.stringify(ov) === JSON.stringify(nv)) return;
    const leaf = k.split(".").slice(-1)[0];
    if (ov === undefined) out.push({ kind: "ADDED", target, property: k, oldValue: null, newValue: fmtVal(nv), summary: `Added ${leaf}` });
    else if (nv === undefined) out.push({ kind: "REMOVED", target, property: k, oldValue: fmtVal(ov), newValue: null, summary: `Removed ${leaf}` });
    else out.push({ kind: "MODIFIED", target, property: k, oldValue: fmtVal(ov), newValue: fmtVal(nv), summary: `Changed ${leaf}` });
  });
}

function collectComponents(node: Json | undefined, trail: string[], out: Map<string, { [k: string]: Json }>): void {
  if (!isObj(node)) return;
  const name = isObj(node.meta) && typeof node.meta.name === "string" ? node.meta.name : "component";
  const t = [...trail, name];
  out.set(t.join(" / "), node);
  if (Array.isArray(node.children)) node.children.forEach((c) => collectComponents(c, t, out));
}

function looksLikeTags(el: Json): boolean {
  if (!isObj(el) || !Array.isArray(el.tags) || el.tags.length === 0) return false;
  return el.tags.every(
    (item) =>
      isObj(item) &&
      typeof item.name === "string" &&
      item.name.trim().length > 0 &&
      ("tagType" in item || "valueSource" in item || "dataType" in item || Array.isArray(item.tags))
  );
}

function indexTags(parent: { [k: string]: Json } | undefined): Map<string, { [k: string]: Json }> | null {
  const result = new Map<string, { [k: string]: Json }>();
  if (!parent || !("tags" in parent)) return result;
  if (!Array.isArray(parent.tags)) return null;
  const counts = new Map<string, number>();
  for (const item of parent.tags) {
    if (!isObj(item) || typeof item.name !== "string" || !item.name.trim()) return null;
    const base = item.name;
    const next = (counts.get(base) || 0) + 1;
    counts.set(base, next);
    let key = next === 1 ? base : `${base}#${next}`;
    while (result.has(key)) {
      const bump = (counts.get(base) || 0) + 1;
      counts.set(base, bump);
      key = `${base}#${bump}`;
    }
    result.set(key, item);
  }
  return result;
}

function diffTags(
  tagPath: string,
  oldTag: { [k: string]: Json } | undefined,
  newTag: { [k: string]: Json } | undefined,
  out: SemanticChange[]
): void {
  const before = indexTags(oldTag);
  const after = indexTags(newTag);
  if (!oldTag || !newTag) {
    const added = !oldTag;
    const tag = (added ? newTag : oldTag) as { [k: string]: Json };
    const type = String(tag.tagType ?? (Array.isArray(tag.tags) ? "Folder" : "AtomicTag"));
    out.push({
      kind: added ? "ADDED" : "REMOVED",
      target: tagPath,
      property: "tag",
      oldValue: added ? null : type,
      newValue: added ? type : null,
      summary: `${added ? "Added" : "Removed"} ${type}`,
    });
  } else {
    const omit = before && after ? ["tags"] : [];
    compareFlat(tagPath || "Tags / UDTs", flatten(oldTag, "", new Map(), omit), flatten(newTag, "", new Map(), omit), out);
  }
  if (!before || !after) return;
  const names = Array.from(new Set([...before.keys(), ...after.keys()]));
  for (const name of names) {
    diffTags(tagPath ? `${tagPath} / ${name}` : name, before.get(name), after.get(name), out);
  }
}

function semanticDiff(path: string, oldText: string | null, newText: string | null): SemanticDiffResponse {
  if (!path.endsWith(".json")) {
    return { path, resourceType: "File", supported: false, headline: "Semantic diff is available for Perspective views and JSON config resources.", changes: [] };
  }
  let a: Json = {};
  let b: Json = {};
  try {
    a = oldText ? (JSON.parse(oldText) as Json) : {};
    b = newText ? (JSON.parse(newText) as Json) : {};
  } catch {
    return { path, resourceType: "JSON", supported: false, headline: "Could not parse JSON — showing text diff instead.", changes: [] };
  }
  const changes: SemanticChange[] = [];
  const lower = path.toLowerCase();
  const isView = (isObj(a) && isObj(a.root)) || (isObj(b) && isObj(b.root));
  const isTags = !isView && (lower === "tags.json" || lower.endsWith("/tags.json") || looksLikeTags(a) || looksLikeTags(b));
  const viewName = path.split("/").slice(-2, -1)[0] || "view";
  if (isTags) {
    const tagRoot = (el: Json): { [k: string]: Json } => (isObj(el) ? el : Array.isArray(el) ? { tags: el } : { value: el });
    diffTags("", tagRoot(a), tagRoot(b), changes);
    const added = changes.filter((c) => c.kind === "ADDED").length;
    const removed = changes.filter((c) => c.kind === "REMOVED").length;
    const modified = changes.filter((c) => c.kind === "MODIFIED").length;
    const tagParts: string[] = [];
    if (added) tagParts.push(`${added} added`);
    if (modified) tagParts.push(`${modified} modified`);
    if (removed) tagParts.push(`${removed} removed`);
    return {
      path,
      resourceType: "Tags / UDTs",
      supported: true,
      headline: changes.length ? `Tags / UDTs — ${tagParts.join(", ")}` : "No semantic changes detected",
      changes,
    };
  }
  if (isView) {
    // View-level props / custom / params
    compareFlat(`view / ${viewName}`, flatten(a, "", new Map(), ["root"]), flatten(b, "", new Map(), ["root"]), changes);
    const ca = new Map<string, { [k: string]: Json }>();
    const cb = new Map<string, { [k: string]: Json }>();
    collectComponents(isObj(a) ? a.root : undefined, [], ca);
    collectComponents(isObj(b) ? b.root : undefined, [], cb);
    cb.forEach((node, key) => {
      if (!ca.has(key)) {
        const props = isObj(node.props) && typeof node.props.path === "string" ? ` → ${node.props.path}` : "";
        changes.push({ kind: "ADDED", target: key, property: null, oldValue: null, newValue: String(node.type ?? "component"), summary: `Added ${String(node.type ?? "component")} component${props}` });
      }
    });
    ca.forEach((node, key) => {
      if (!cb.has(key)) changes.push({ kind: "REMOVED", target: key, property: null, oldValue: String(node.type ?? "component"), newValue: null, summary: `Removed ${String(node.type ?? "component")} component` });
    });
    ca.forEach((na, key) => {
      const nb = cb.get(key);
      if (!nb) return;
      const skip = ["children", "propConfig", "meta"];
      compareFlat(key, flatten(na, "", new Map(), skip), flatten(nb, "", new Map(), skip), changes);
      const pa = isObj(na.propConfig) ? na.propConfig : {};
      const pb = isObj(nb.propConfig) ? nb.propConfig : {};
      Array.from(new Set([...Object.keys(pa), ...Object.keys(pb)])).forEach((prop) => {
        const ba = isObj(pa[prop]) ? (pa[prop] as { [k: string]: Json }).binding : undefined;
        const bb = isObj(pb[prop]) ? (pb[prop] as { [k: string]: Json }).binding : undefined;
        if (JSON.stringify(ba) === JSON.stringify(bb)) return;
        const verb = ba === undefined ? "added" : bb === undefined ? "removed" : "changed";
        const type = String((isObj(bb) ? bb.type : isObj(ba) ? ba.type : "") || "");
        changes.push({ kind: "BINDING", target: key, property: prop, oldValue: bindingLabel(ba), newValue: bindingLabel(bb), summary: `${type ? `${type} ` : ""}binding ${verb}` });
      });
    });
    // Bindings on newly added components
    cb.forEach((node, key) => {
      if (ca.has(key) || !isObj(node.propConfig)) return;
      Object.entries(node.propConfig).forEach(([prop, cfg]) => {
        if (!isObj(cfg) || cfg.binding === undefined) return;
        const type = isObj(cfg.binding) ? String(cfg.binding.type ?? "") : "";
        changes.push({ kind: "BINDING", target: key, property: prop, oldValue: null, newValue: bindingLabel(cfg.binding), summary: `${type ? `${type} ` : ""}binding added` });
      });
    });
  } else {
    const leaf = path.split("/").slice(-2, -1)[0] || "config";
    compareFlat(`config / ${leaf}`, flatten(a, "", new Map()), flatten(b, "", new Map()), changes);
  }
  const rank = (c: SemanticChange) =>
    c.property === null ? (c.kind === "ADDED" ? 0 : 1) : c.kind === "BINDING" ? 2 : c.kind === "MODIFIED" ? 3 : c.kind === "ADDED" ? 4 : 5;
  changes.sort((x, y) => rank(x) - rank(y));
  const count = (k: string) => changes.filter((c) => c.kind === k).length;
  const parts: string[] = [];
  const compAdds = changes.filter((c) => c.kind === "ADDED" && c.property === null).length;
  if (compAdds) parts.push(`${compAdds} component${compAdds === 1 ? "" : "s"} added`);
  const propChanges = count("MODIFIED") + count("ADDED") - compAdds + count("REMOVED");
  if (propChanges) parts.push(`${propChanges} propert${propChanges === 1 ? "y" : "ies"} changed`);
  if (count("BINDING")) parts.push(`${count("BINDING")} binding${count("BINDING") === 1 ? "" : "s"} updated`);
  const resourceType = isView ? "Perspective View" : path.endsWith("resource.json") ? "Resource Metadata" : path.startsWith("config/") ? "Ignition Config" : "JSON";
  return {
    path,
    resourceType,
    supported: true,
    headline: changes.length ? `${isView ? viewName : resourceType}: ${parts.join(" · ")}` : "No structural changes",
    changes,
  };
}

function prLink(r: MockRepo, branch: string, baseBranch: string, remoteName: string): PrLinkInfo {
  const remote = r.remotes.find((x) => x.name === remoteName) || r.remotes.find((x) => x.name === "origin") || r.remotes[0];
  if (!remote) {
    return { supported: false, provider: "unknown", remoteName, branch, baseBranch, compareUrl: null, notes: "No remote configured — add one under Sync & Remotes." };
  }
  const url = remote.pushUrl || remote.fetchUrl;
  const m = url.match(/^(?:https?:\/\/(?:[^@/]+@)?([^/]+)\/|git@([^:]+):|ssh:\/\/(?:[^@/]+@)?([^/:]+)(?::\d+)?\/)(.+?)(?:\.git)?\/?$/);
  if (!m) {
    return { supported: false, provider: "unknown", remoteName: remote.name, branch, baseBranch, compareUrl: null, notes: `Unrecognised remote URL ${url}` };
  }
  const host = m[1] || m[2] || m[3];
  const repoPath = m[4];
  const provider = /github/.test(host) ? "github" : /gitlab/.test(host) ? "gitlab" : /bitbucket/.test(host) ? "bitbucket" : /azure|visualstudio/.test(host) ? "azure" : /gitea/.test(host) ? "gitea" : "unknown";
  const enc = encodeURIComponent;
  let compareUrl: string | null = null;
  if (provider === "github" || provider === "gitea") compareUrl = `https://${host}/${repoPath}/compare/${encodeURI(baseBranch)}...${encodeURI(branch)}?expand=1`;
  else if (provider === "gitlab")
    compareUrl = `https://${host}/${repoPath}/-/merge_requests/new?merge_request%5Bsource_branch%5D=${enc(branch)}&merge_request%5Btarget_branch%5D=${enc(baseBranch)}`;
  else if (provider === "bitbucket") compareUrl = `https://${host}/${repoPath}/pull-requests/new?source=${enc(branch)}&dest=${enc(baseBranch)}`;
  else if (provider === "azure") compareUrl = `https://${host}/${repoPath}/pullrequestcreate?sourceRef=${enc(branch)}&targetRef=${enc(baseBranch)}`;
  return {
    supported: compareUrl !== null,
    provider,
    remoteName: remote.name,
    branch,
    baseBranch,
    compareUrl,
    notes: compareUrl ? (r.remoteBranches[`${remote.name}/${branch}`] ? null : `'${branch}' is not on ${remote.name} yet — push it first.`) : `No compare URL template for ${host}.`,
  };
}

/* ======================================================================== */
/* Mock API                                                                 */
/* ======================================================================== */

type Params = Record<string, string | number | boolean | undefined | null>;

function handleGet(path: string, q: Params): unknown {
  if (path === "/overview") {
    const resp: OverviewResponse = {
      gatewayName: "Plant-GW-01",
      ignitionVersion: "8.3.11",
      activeDeploymentMode: "dev",
      protectedMode: false,
      engine: {
        engineType: "NATIVE_CLI",
        gitVersion: "2.47.1",
        worktreesSupported: true,
        nativeCliAvailable: true,
        notes: "Native git CLI detected on PATH; JGit fallback available.",
      },
      repos: world.repos.map(summary),
      activeDesigners: clone(world.designers),
      worktreesBaseDir: "/usr/local/bin/ignition/data/git-worktrees",
    };
    return resp;
  }

  if (path === "/agent/manifest") {
    const resp: AgentManifestResponse = {
      moduleVersion: "0.5.1",
      apiBasePath: "/data/git-studio/api",
      authHeader: "X-Ignition-API-Token",
      worktreesBaseDir: "/usr/local/bin/ignition/data/git-worktrees",
      repoIds: world.repos.filter((x) => x.initialized).map((x) => x.id),
      endpoints: [
        "GET  /agent/manifest",
        "GET  /overview",
        "POST /agent/worktree/claim",
        "GET  /agent/worktrees?repoId=",
        "GET  /agent/worktree/files?repoId=&worktreePath=&prefix=",
        "GET  /agent/worktree/file?repoId=&worktreePath=&path=",
        "POST /agent/worktree/file",
        "POST /agent/worktree/delete-file",
        "GET  /agent/worktree/validate?repoId=&worktreePath=",
        "GET  /agent/worktree/merge-preview?repoId=&worktreePath=",
        "POST /agent/worktree/renew-lease",
        "GET  /agent/worktree/previews?repoId=&worktreePath=",
        "POST /agent/worktree/preview",
        "POST /agent/worktree/commit",
        "POST /agent/worktree/status",
        "GET  /diff?repoId=&path=&worktreePath=",
        "GET  /diff/semantic?repoId=&path=&worktreePath=",
        "GET  /conflicts?repoId=",
        "POST /agent/worktree/approve (REVIEWER/ADMIN)",
        "POST /agent/worktree/promote (RELEASER/ADMIN)",
      ],
      quickStartGuide: [
        "1. Claim a worktree: POST /agent/worktree/claim { repoId, agentName, task } returns its folder path.",
        "2. Edit files remotely via /agent/worktree/files and /agent/worktree/file (no bind mount needed).",
        "3. Commit: POST /agent/worktree/commit { repoId, worktreePath, message, markReady: true }.",
        "4. A human reviews the visual & semantic diff in Git Studio, approves the commit SHA, and merges to live.",
      ].join("\n"),
    };
    return resp;
  }

  if (path === "/ssh/keys") return world.sshKeys;
  if (path === "/ssh/known-hosts") return world.knownHosts;

  const r = repoOf(q.repoId);

  if (path === "/conflicts") {
    const resp: ConflictListResponse = { repoId: r.id, merging: !!r.merge, conflicts: (r.merge?.conflicts || []).map(toConflictFile) };
    return resp;
  }

  if (path === "/diff/semantic") {
    const sides = diffSides(r, q);
    return semanticDiff(sides.path, sides.old, sides.nu);
  }

  if (path === "/pr/link") {
    const branch = String(q.branch || r.current || "");
    if (!branch) throw new Error("branch is required");
    return prLink(r, branch, String(q.baseBranch || "main"), String(q.remote || "origin"));
  }

  if (path === "/agent/worktrees") return r.worktrees.map((w) => agentInfo(r, w));

  if (path === "/agent/worktree/previews") {
    const wtPath = String(q.worktreePath || "");
    const wt = r.worktrees.find((w) => w.path === wtPath);
    const key = `${r.id}::${wtPath}`;
    const raw = world.visualPreviews[key] || [];
    const reqRes = String(q.resourcePath || "").replace(/\/view\.json$/, "");
    const filtered = reqRes
      ? raw.filter((c) => {
          const capRes = (c.resourcePath || "").replace(/\/view\.json$/, "");
          return capRes === reqRes || capRes.endsWith(reqRes) || c.viewPath === reqRes;
        })
      : raw;
    const head = wt ? (wt.branch ? r.branches[wt.branch] || wt.headSha : wt.headSha) : "";
    const resp: VisualPreviewResponse = {
      repoId: r.id,
      worktreePath: wtPath,
      currentHeadSha: head,
      captures: filtered.map((c) => ({ ...c, stale: !!head && !!c.headSha && c.headSha !== head })),
    };
    return resp;
  }

  if (path === "/agent/worktree/validate") {
    const report: ValidationReport = { valid: true, issues: [] };
    return report;
  }

  if (path === "/agent/worktree/merge-preview") {
    const wt = r.worktrees.find((w) => w.path === q.worktreePath);
    if (!wt) throw new Error("Worktree not found");
    const src = wt.branch ? r.branches[wt.branch] : wt.headSha;
    const tw = threeWay(r, src, wt.branch || wt.name);
    const preview: MergePreviewResult = {
      clean: tw.conflicts.length === 0,
      mergeBaseSha: mergeBase(r, headSha(r), src),
      liveHeadSha: headSha(r),
      worktreeHeadSha: src,
      conflictPaths: tw.conflicts.map((c) => c.path),
      siblingOverlaps: [],
    };
    return preview;
  }

  if (path === "/status") {
    const hide = String(q.hideMetadata) === "true";
    const all = r.changes.map(toFileChange);
    const files = hide ? all.filter((f) => !f.metadataOnly) : all;
    const ab = r.current ? aheadBehind(r, r.current) : { ahead: 0, behind: 0 };
    const resp: StatusResponse = {
      repoId: r.id,
      initialized: r.initialized,
      branch: r.current || headSha(r).slice(0, 7),
      headSha: headSha(r),
      detachedHead: !r.current,
      upstream: r.current ? r.upstreams[r.current] || null : null,
      ahead: ab.ahead,
      behind: ab.behind,
      merging: !!r.merge,
      hasConflicts: !!r.merge && r.merge.conflicts.length > 0,
      hasGitignore: r.hasGitignore,
      protectedMode: false,
      hiddenMetadataCount: hide ? all.length - files.length : 0,
      sensitiveWarnings: r.changes
        .filter((c) => c.sensitiveReason)
        .map((c) => `${c.path.split("/").slice(-2).join("/")}: ${c.sensitiveReason}`),
      files,
      groups: toGroups(files),
      activeDesignerCount: world.designers.length,
    };
    return resp;
  }

  if (path === "/graph") {
    let commits = r.commits;
    const branch = q.branch ? String(q.branch) : "";
    if (branch) {
      const set = reachable(r, r.branches[branch] || r.remoteBranches[branch]);
      commits = commits.filter((c) => set.has(c.sha));
    }
    const search = q.search ? String(q.search).toLowerCase() : "";
    if (search) {
      commits = commits.filter(
        (c) =>
          c.subject.toLowerCase().includes(search) ||
          c.author.toLowerCase().includes(search) ||
          c.sha.startsWith(search) ||
          (c.body || "").toLowerCase().includes(search)
      );
    }
    const limit = Number(q.limit) || 150;
    const limited = commits.slice(0, limit);
    const { rows, maxLanes } = layoutGraph(r, limited);
    const resp: GraphResponse = {
      repoId: r.id,
      headSha: headSha(r),
      currentBranch: r.current || "",
      maxLanes,
      totalCommits: commits.length,
      rows,
    };
    return resp;
  }

  if (path.startsWith("/commit/")) {
    const sha = decodeURIComponent(path.slice("/commit/".length));
    const c = findCommit(r, sha);
    if (!c) throw new Error(`Commit ${sha} not found`);
    const files = c.files.map((f) => toFileChange({ path: f.path, status: f.status, staged: false }));
    let adds = 0;
    let dels = 0;
    c.files.forEach((f) => {
      const d = makeDiff(r.id, f.path, f.old, f.new, "", "");
      adds += d.additions;
      dels += d.deletions;
    });
    const resp: CommitDetailResponse = {
      repoId: r.id,
      commit: commitInfo(r, c),
      files,
      groups: toGroups(files),
      additions: adds,
      deletions: dels,
    };
    return resp;
  }

  if (path === "/branches") {
    const out: BranchInfo[] = [];
    const subjectOf = (sha: string) => r.commits.find((c) => c.sha === sha);
    Object.entries(r.branches).forEach(([name, sha]) => {
      const c = subjectOf(sha);
      const ab = aheadBehind(r, name);
      const wt = r.worktrees.find((w) => w.branch === name);
      out.push({
        name,
        fullName: `refs/heads/${name}`,
        sha,
        shortSha: sha.slice(0, 7),
        remote: false,
        current: r.current === name,
        upstream: r.upstreams[name] || null,
        ahead: ab.ahead,
        behind: ab.behind,
        lastCommitSubject: c?.subject || "",
        lastCommitEpochSeconds: c?.epoch || 0,
        checkedOutWorktreePath: wt ? wt.path : null,
      });
    });
    Object.entries(r.remoteBranches).forEach(([name, sha]) => {
      const c = subjectOf(sha);
      out.push({
        name,
        fullName: `refs/remotes/${name}`,
        sha,
        shortSha: sha.slice(0, 7),
        remote: true,
        current: false,
        upstream: null,
        ahead: 0,
        behind: 0,
        lastCommitSubject: c?.subject || "",
        lastCommitEpochSeconds: c?.epoch || 0,
        checkedOutWorktreePath: null,
      });
    });
    return out;
  }

  if (path === "/worktrees") return worktreeInfos(r);

  if (path === "/worktrees/resources") {
    const wt = r.worktrees.find((w) => w.path === q.worktreePath);
    if (!wt) throw new Error("Worktree not found");
    return wt.resources.map(toResInfo);
  }

  if (path === "/diff") {
    const sides = diffSides(r, q);
    return makeDiff(r.id, sides.path, sides.old, sides.nu, sides.oldLabel, sides.newLabel);
  }

  if (path === "/stashes") {
    const out: StashEntry[] = r.stashes.map((s, i) => ({
      index: i,
      ref: `stash@{${i}}`,
      sha: s.sha,
      message: s.message,
      epochSeconds: s.epoch,
    }));
    return out;
  }

  if (path === "/remotes") return clone(r.remotes);

  throw new Error(`Mock GET route not implemented: ${path}`);
}

function handleSshPost(path: string, b: Record<string, unknown>): SshKeyInfo | ActionResponse {
  const str = (k: string) => (typeof b[k] === "string" ? (b[k] as string) : "");
  const label = str("label").trim();
  const now = Math.floor(Date.now() / 1000);
  if (path === "/ssh/known-hosts/add") {
    const host = str("host").trim();
    const keyType = str("keyType").trim() || "ssh-ed25519";
    const keyBase64 = str("keyBase64").trim();
    if (!host || !keyBase64) return fail("Host and base64 public key are required");
    world.knownHosts = world.knownHosts.filter((h) => h.host !== host);
    world.knownHosts.push({ host, keyType, fingerprint: `SHA256:${fakeB64(`kh-${host}`, 43)}` });
    return ok(`Trusted SSH host '${host}'`);
  }
  if (path === "/ssh/known-hosts/remove") {
    const host = str("host").trim();
    world.knownHosts = world.knownHosts.filter((h) => h.host !== host);
    return ok(`Removed trusted SSH host '${host}'`);
  }
  if (path === "/ssh/delete") {
    const key = world.sshKeys.find((k) => k.id === str("id"));
    if (!key) return fail("SSH key not found");
    world.sshKeys = world.sshKeys.filter((k) => k !== key);
    return ok(`Deleted SSH key '${key.label}'`);
  }
  if (!label) throw new Error("A label is required");
  if (world.sshKeys.some((k) => k.label.toLowerCase() === label.toLowerCase())) throw new Error(`An SSH key named '${label}' already exists`);
  const id = `key-${slugify(label)}-${now.toString(36)}`;
  if (path === "/ssh/generate") {
    const key = mockSshKey(id, label, "ed25519", !!str("passphrase"), now);
    world.sshKeys.push(key);
    return key;
  }
  // /ssh/import
  const pem = str("privateKey").trim();
  if (!/-----BEGIN [A-Z ]*PRIVATE KEY-----[\s\S]+-----END [A-Z ]*PRIVATE KEY-----/.test(pem)) throw new Error("Not a PEM / OpenSSH private key");
  if (/ENCRYPTED/.test(pem) && !str("passphrase")) throw new Error("This key is encrypted — enter its passphrase");
  const algorithm = /BEGIN RSA/.test(pem) ? "rsa-4096" : /BEGIN EC/.test(pem) ? "ecdsa-p256" : "ed25519";
  const key = mockSshKey(id, label, algorithm, !!str("passphrase"), now);
  world.sshKeys.push(key);
  return key;
}

function handlePost(path: string, b: Record<string, unknown>): ActionResponse | AgentClaimResponse | SshKeyInfo {
  if (path.startsWith("/ssh/")) return handleSshPost(path, b);
  const force = b.force === true;
  const r = repoOf(b.repoId);
  const str = (k: string) => (typeof b[k] === "string" ? (b[k] as string) : "");
  const MERGE_BUSY = ["/branch/merge", "/branch/checkout", "/agent/worktree/promote", "/remote/pull", "/commit/cherry-pick", "/commit/revert"];
  if (r.merge && MERGE_BUSY.includes(path)) {
    return { ...fail(`A merge of '${r.merge.source}' is in progress`, "Resolve the conflicts and Complete Merge, or Abort Merge, first."), code: "MERGE_CONFLICT", blockedPaths: r.merge.conflicts.map((c) => c.path) };
  }

  switch (path) {
    case "/repo/init": {
      const branch = str("defaultBranch") || "main";
      r.initialized = true;
      r.hasGitignore = true;
      r.current = branch;
      const c: MockCommit = {
        sha: newSha("init"),
        parents: [],
        author: "Demo Admin",
        email: "admin@gateway.local",
        epoch: Math.floor(Date.now() / 1000),
        subject: "Initialize repository with Ignition 8.3 .gitignore",
        body: null,
        files: [add(".gitignore", GITIGNORE)],
      };
      r.commits = [c];
      r.branches = { [branch]: c.sha };
      r.changes = [
        { path: "projects/LegacyHMI/com.inductiveautomation.perspective/views/Home/view.json", status: "UNTRACKED", staged: false, head: null, work: MAIN_V1 },
        { path: "projects/LegacyHMI/com.inductiveautomation.perspective/views/Home/resource.json", status: "UNTRACKED", staged: false, head: null, work: resourceJson("admin", "2026-12-21T12:00:00Z") },
      ];
      return ok(`Initialized empty Git repository on '${branch}'`, { detail: `${r.path}/.git` });
    }

    case "/stage": {
      const paths = (b.paths as string[]) || [];
      const sensitive = r.changes.filter((c) => paths.includes(c.path) && c.sensitiveReason);
      if (sensitive.length > 0 && !force) {
        return {
          ok: false,
          code: "WARNING_SENSITIVE",
          message: "Refusing to stage files that may contain secrets.",
          detail: sensitive.map((s) => s.sensitiveReason).join("; "),
          rescanned: false,
          activeDesigners: null,
          blockedPaths: sensitive.map((s) => s.path),
        };
      }
      r.changes.forEach((c) => paths.includes(c.path) && (c.staged = true));
      return ok(`Staged ${paths.length} file${paths.length === 1 ? "" : "s"}`);
    }

    case "/unstage": {
      const paths = (b.paths as string[]) || [];
      r.changes.forEach((c) => paths.includes(c.path) && (c.staged = false));
      return ok(`Unstaged ${paths.length} file${paths.length === 1 ? "" : "s"}`);
    }

    case "/discard": {
      const g = designerGuard(force, "Discarding changes");
      if (g) return g;
      const paths = (b.paths as string[]) || [];
      r.changes = r.changes.filter((c) => !paths.includes(c.path));
      return ok(`Discarded changes in ${paths.length} file${paths.length === 1 ? "" : "s"}`, { rescanned: true });
    }

    case "/commit": {
      const msg = str("message").trim();
      const amend = b.amend === true;
      const staged = r.changes.filter((c) => c.staged);
      if (!amend && staged.length === 0) return fail("Nothing staged to commit");
      if (!amend && !msg) return fail("Commit message is required");
      const [subject, ...rest] = msg.split("\n");
      const body = rest.join("\n").trim() || null;
      const files = staged.map((c) => ({ path: c.path, status: c.status === "UNTRACKED" ? "ADDED" : c.status, old: c.head, new: c.work }));
      if (amend) {
        const prev = r.commits.find((c) => c.sha === headSha(r));
        if (!prev) return fail("No commit to amend");
        r.commits = r.commits.filter((c) => c !== prev);
        const c = newCommit(r, subject || prev.subject, body ?? prev.body, [...prev.files, ...files], prev.parents);
        r.changes = r.changes.filter((x) => !x.staged);
        return ok(`Amended ${c.sha.slice(0, 7)}`, { detail: c.subject });
      }
      const c = newCommit(r, subject, body, files);
      r.changes = r.changes.filter((x) => !x.staged);
      return ok(`[${r.current || "detached"} ${c.sha.slice(0, 7)}] ${subject}`, { detail: `${files.length} file(s) committed` });
    }

    case "/branch/create": {
      const name = str("name");
      if (r.branches[name]) return fail(`A branch named '${name}' already exists`);
      const start = str("startPoint");
      const target = start ? findCommit(r, start)?.sha : headSha(r);
      if (!target) return fail(`Invalid start point '${start}'`);
      const checkout = b.checkout !== false;
      if (checkout) {
        const g = designerGuard(force, "Checking out a new branch");
        if (g) return g;
      }
      r.branches[name] = target;
      if (checkout) {
        r.current = name;
        r.detachedSha = null;
      }
      return ok(checkout ? `Switched to a new branch '${name}'` : `Created branch '${name}'`, { rescanned: checkout });
    }

    case "/branch/checkout": {
      const target = str("branch");
      const g = designerGuard(force, `Checking out '${target}'`);
      if (g) return g;
      if (r.branches[target]) {
        const wt = r.worktrees.find((w) => w.branch === target);
        if (wt) return fail(`'${target}' is already checked out at '${wt.path}'`, "Use the Worktrees tab or remove that worktree first.");
        r.current = target;
        r.detachedSha = null;
        return ok(`Switched to branch '${target}'`, { rescanned: true });
      }
      const c = findCommit(r, target);
      if (!c) return fail(`pathspec '${target}' did not match any branch or commit`);
      r.current = null;
      r.detachedSha = c.sha;
      return ok(`HEAD is now at ${c.sha.slice(0, 7)} (detached)`, { detail: c.subject, rescanned: true });
    }

    case "/branch/merge": {
      const src = str("sourceBranch");
      const g = designerGuard(force, `Merging '${src}'`);
      if (g) return g;
      const c = findCommit(r, src);
      if (!c) return fail(`'${src}' is not a valid merge source`);
      if (reachable(r, headSha(r)).has(c.sha)) return ok("Already up to date.");
      const into = r.current || "HEAD";
      const label = r.branches[src] || r.remoteBranches[src] ? src : c.sha.slice(0, 7);
      const tw = threeWay(r, c.sha, label);
      if (tw.conflicts.length > 0) {
        r.merge = { source: label, sourceSha: c.sha, into, conflicts: tw.conflicts, files: tw.files, worktreePath: null, cleanup: false };
        return conflictResponse(r, label);
      }
      newCommit(r, `Merge ${r.branches[src] ? "branch" : r.remoteBranches[src] ? "remote-tracking branch" : "commit"} '${label}' into ${into}`, null, c.files, [headSha(r), c.sha]);
      return ok(`Merged '${label}' into ${into}`, { rescanned: true });
    }

    case "/commit/cherry-pick": {
      const g = designerGuard(force, "Cherry-picking");
      if (g) return g;
      const c = findCommit(r, str("sha"));
      if (!c) return fail("Commit not found");
      const nc = newCommit(r, c.subject, `${c.body ? c.body + "\n\n" : ""}(cherry picked from commit ${c.sha})`, c.files);
      return ok(`Cherry-picked ${c.sha.slice(0, 7)} as ${nc.sha.slice(0, 7)}`, { rescanned: true });
    }

    case "/commit/revert": {
      const g = designerGuard(force, "Reverting");
      if (g) return g;
      const c = findCommit(r, str("sha"));
      if (!c) return fail("Commit not found");
      const files = c.files.map((f) => ({ ...f, old: f.new, new: f.old }));
      const nc = newCommit(r, `Revert "${c.subject}"`, `This reverts commit ${c.sha}.`, files);
      return ok(`Reverted ${c.sha.slice(0, 7)} → ${nc.sha.slice(0, 7)}`, { rescanned: true });
    }

    case "/tag/create": {
      const name = str("name");
      if (r.tags[name]) return fail(`Tag '${name}' already exists`);
      const c = findCommit(r, str("target"));
      if (!c) return fail("Target commit not found");
      r.tags[name] = c.sha;
      return ok(`Created tag '${name}' at ${c.sha.slice(0, 7)}`);
    }

    case "/worktree/add": {
      const name = str("name");
      if (r.worktrees.some((w) => w.name === name)) return fail(`Worktree '${name}' already exists`);
      let branch: string | null = str("branch") || null;
      const start = str("startPoint");
      const startSha = start ? findCommit(r, start)?.sha : headSha(r);
      if (!startSha) return fail(`Invalid start point '${start}'`);
      if (b.createBranch === true && branch) {
        if (r.branches[branch]) return fail(`Branch '${branch}' already exists`);
        r.branches[branch] = startSha;
      } else if (branch) {
        if (!r.branches[branch]) return fail(`Branch '${branch}' not found`);
        if (r.current === branch || r.worktrees.some((w) => w.branch === branch))
          return fail(`'${branch}' is already checked out in another worktree`);
      }
      const headOf = branch ? r.branches[branch] : startSha;
      const base = r.worktrees[0]?.resources || [];
      r.worktrees.push({
        name,
        path: `/usr/local/bin/ignition/data/git-worktrees/${name}`,
        branch,
        headSha: headOf,
        locked: false,
        lockReason: null,
        prunable: false,
        dirtyCount: 0,
        resources: base.map((res) => ({ ...res, status: "SAME", wt: res.live })).filter((res) => res.live !== null),
      });
      if (!branch) branch = null;
      return ok(`Preparing worktree '${name}' (${branch ? `branch '${branch}'` : `detached HEAD ${headOf.slice(0, 7)}`})`, {
        detail: `/usr/local/bin/ignition/data/git-worktrees/${name}`,
      });
    }

    case "/worktree/remove": {
      const p = str("worktreePath");
      const wt = r.worktrees.find((w) => w.path === p);
      if (!wt) return fail("Worktree not found");
      if (wt.locked && !force) return fail(`'${wt.name}' is locked`, `Reason: ${wt.lockReason || "(none)"}. Unlock it or force remove.`);
      if (wt.dirtyCount > 0 && !force) return fail(`'${wt.name}' contains modified or untracked files`, "Use force remove to delete it anyway.");
      r.worktrees = r.worktrees.filter((w) => w !== wt);
      return ok(`Removed worktree '${wt.name}'`);
    }

    case "/worktree/lock": {
      const wt = r.worktrees.find((w) => w.path === str("worktreePath"));
      if (!wt) return fail("Worktree not found");
      wt.locked = true;
      wt.lockReason = str("reason") || null;
      return ok(`Locked worktree '${wt.name}'`);
    }

    case "/worktree/unlock": {
      const wt = r.worktrees.find((w) => w.path === str("worktreePath"));
      if (!wt) return fail("Worktree not found");
      wt.locked = false;
      wt.lockReason = null;
      return ok(`Unlocked worktree '${wt.name}'`);
    }

    case "/worktree/prune": {
      const before = r.worktrees.length;
      r.worktrees = r.worktrees.filter((w) => !w.prunable);
      const n = before - r.worktrees.length;
      return ok(n > 0 ? `Pruned ${n} stale worktree(s)` : "No stale worktrees to prune");
    }

    case "/worktree/import-resource": {
      const wt = r.worktrees.find((w) => w.path === str("worktreePath"));
      const res = wt?.resources.find((x) => x.relativePath === str("relativePath"));
      if (!wt || !res) return fail("Resource not found in worktree");
      const g = designerGuard(force, `Importing '${res.relativePath.split("/").pop()}' into the live Gateway`);
      if (g) return g;
      importResources(r, wt, [res]);
      return ok(`Imported ${res.relativePath.split("/").pop()} from '${wt.name}' into live Gateway`, {
        detail: `${res.fileCount} file(s) copied · now visible in Changes`,
        rescanned: true,
      });
    }

    case "/stash/push": {
      if (r.changes.length === 0) return fail("No local changes to save");
      r.stashes.unshift({
        sha: newSha("stash"),
        message: `On ${r.current || "HEAD"}: ${str("message") || "WIP"}`,
        epoch: Math.floor(Date.now() / 1000),
        changes: r.changes.map((c) => ({ ...c, staged: false })),
      });
      r.changes = [];
      return ok("Saved working directory and index state", { rescanned: true });
    }

    case "/stash/pop": {
      const g = designerGuard(force, "Applying a stash");
      if (g) return g;
      const idx = Number(b.index) || 0;
      const s = r.stashes[idx];
      if (!s) return fail("Stash not found");
      s.changes.forEach((c) => {
        if (!r.changes.some((x) => x.path === c.path)) r.changes.push(c);
      });
      r.stashes.splice(idx, 1);
      return ok(`Applied and dropped stash@{${idx}}`, { detail: s.message, rescanned: true });
    }

    case "/stash/drop": {
      const idx = Number(b.index) || 0;
      if (!r.stashes[idx]) return fail("Stash not found");
      r.stashes.splice(idx, 1);
      return ok(`Dropped stash@{${idx}}`);
    }

    case "/remote/add": {
      const name = str("name");
      if (r.remotes.some((x) => x.name === name)) return fail(`Remote '${name}' already exists`);
      r.remotes.push({
        name,
        fetchUrl: str("url"),
        pushUrl: str("url"),
        hasStoredCredential: !!str("token") || !!str("sshKeyId"),
        username: str("username") || (str("sshKeyId") ? world.sshKeys.find((k) => k.id === str("sshKeyId"))?.label || "ssh key" : null),
      });
      const key = world.sshKeys.find((k) => k.id === str("sshKeyId"));
      return ok(`Added remote '${name}'`, {
        detail: key ? `Authenticates with SSH key '${key.label}'` : str("token") ? "Credential stored in Gateway secret store" : null,
      });
    }

    case "/remote/remove": {
      const name = str("name");
      r.remotes = r.remotes.filter((x) => x.name !== name);
      Object.keys(r.remoteBranches).forEach((k) => k.startsWith(`${name}/`) && delete r.remoteBranches[k]);
      return ok(`Removed remote '${name}'`);
    }

    case "/remote/fetch": {
      const remote = str("remote");
      if (r.remotes.length === 0) return fail("No remotes configured");
      return ok(`Fetched ${remote || "all remotes"}`, { detail: "Already up to date with origin (demo)." });
    }

    case "/remote/pull": {
      const g = designerGuard(force, "Pulling");
      if (g) return g;
      const branch = str("branch") || r.current || "";
      const up = r.upstreams[branch];
      if (!up) return fail(`No upstream configured for '${branch}'`, "Push with 'Set upstream' first.");
      const ab = aheadBehind(r, branch);
      if (ab.behind === 0) return ok("Already up to date.");
      r.branches[branch] = r.remoteBranches[up];
      return ok(`Fast-forwarded '${branch}' to ${up}`, { rescanned: true });
    }

    case "/remote/push": {
      const remote = str("remote") || "origin";
      const branch = str("branch") || r.current || "";
      if (!r.remotes.some((x) => x.name === remote)) return fail(`Remote '${remote}' does not exist`);
      if (!r.branches[branch]) return fail(`Branch '${branch}' does not exist`);
      const up = `${remote}/${branch}`;
      r.remoteBranches[up] = r.branches[branch];
      if (b.setUpstream === true || r.upstreams[branch]) r.upstreams[branch] = up;
      return ok(`Pushed ${branch} to ${up}${b.forceWithLease ? " (force-with-lease)" : ""}`, {
        detail: b.setUpstream === true ? `Branch '${branch}' set up to track '${up}'.` : null,
      });
    }

    case "/rescan":
      return ok("Ignition 8.3 filesystem rescan requested", { rescanned: true, detail: "Projects and config resources reloaded." });

    case "/commit/restore-file": {
      const p = str("path");
      const name = p.split("/").slice(-2).join("/");
      const c = findCommit(r, str("sha"));
      const f = c?.files.find((x) => x.path === p);
      if (!c || !f) return fail(`'${p}' is not part of commit ${str("sha").slice(0, 7)}`);
      const g = designerGuard(force, `Restoring '${name}' from ${c.sha.slice(0, 7)}`);
      if (g) return g;
      const live = reachable(r, headSha(r));
      const headFile = r.commits.filter((x) => live.has(x.sha)).flatMap((x) => x.files).find((x) => x.path === p);
      const headContent = headFile ? headFile.new : null;
      const existing = r.changes.find((x) => x.path === p);
      if (existing) existing.work = f.new;
      else if (headContent === f.new && headFile) return ok(`${name} already matches ${c.sha.slice(0, 7)}`);
      else r.changes.push({ path: p, status: headFile ? "MODIFIED" : "UNTRACKED", staged: false, head: headContent, work: f.new });
      return ok(`Restored ${name} from ${c.sha.slice(0, 7)}`, { rescanned: true, detail: "Now an uncommitted change — review it in Changes." });
    }

    case "/agent/worktree/claim": {
      const claimFail = (message: string): AgentClaimResponse => ({ ok: false, message, code: "ERROR", worktree: null });
      const agentName = (str("agentName") || "human").toLowerCase();
      const task = str("task").trim();
      if (!task) return claimFail("A task summary is required");
      const slug = slugify(task);
      const branch = str("branch") || `agent/${agentName}/${slug}`;
      if (r.branches[branch]) return claimFail(`Branch '${branch}' already exists`);
      const baseRef = str("baseRef") || r.current || "";
      const baseSha = baseRef ? findCommit(r, baseRef)?.sha : headSha(r);
      if (!baseSha) return claimFail(`Invalid base '${baseRef}'`);
      const name = str("name") || `${agentName}-${slug}`;
      if (r.worktrees.some((w) => w.name === name)) return claimFail(`Worktree '${name}' already exists`);
      const now = Math.floor(Date.now() / 1000);
      r.branches[branch] = baseSha;
      const seen = new Set<string>();
      const resources = r.worktrees
        .flatMap((w) => w.resources)
        .filter((res) => res.live !== null && !seen.has(res.relativePath) && !!seen.add(res.relativePath))
        .map((res) => ({ ...res, status: "SAME", wt: res.live }));
      const wt: MockWorktree = {
        name,
        path: `/usr/local/bin/ignition/data/git-worktrees/${name}`,
        branch,
        headSha: baseSha,
        locked: false,
        lockReason: null,
        prunable: false,
        dirtyCount: 0,
        resources,
        agent: { agentName, task, status: "WORKING", created: now, updated: now, baseBranch: r.branches[baseRef] ? baseRef : null, note: null },
      };
      r.worktrees.unshift(wt);
      return { ok: true, message: `Claimed '${name}' on ${branch}`, code: "OK", worktree: agentInfo(r, wt) };
    }

    case "/agent/worktree/status": {
      const wt = r.worktrees.find((w) => w.path === str("worktreePath"));
      if (!wt) return fail("Worktree not found");
      const status = str("status").toUpperCase();
      if (!["WORKING", "READY", "MERGED", "ABANDONED"].includes(status)) return fail(`Unknown status '${status}'`);
      const now = Math.floor(Date.now() / 1000);
      wt.agent = wt.agent || { agentName: "human", task: wt.name, status, created: now, updated: now, baseBranch: r.current, note: null };
      wt.agent.status = status;
      wt.agent.updated = now;
      if (str("note")) wt.agent.note = str("note");
      return ok(`'${wt.agent.task}' marked ${status}`);
    }

    case "/agent/worktree/commit": {
      const wt = r.worktrees.find((w) => w.path === str("worktreePath"));
      if (!wt) return fail("Worktree not found");
      const msg = str("message").trim();
      if (!msg) return fail("Commit message is required");
      if (!wt.branch) return fail("Worktree is on a detached HEAD", "Create a branch in the worktree first.");
      if (wt.dirtyCount === 0) return fail("Nothing to commit, worktree clean", "The agent has no uncommitted edits in this worktree.");
      const [subject, ...rest] = msg.split("\n");
      const who = wt.agent && wt.agent.agentName !== "human" ? wt.agent.agentName : null;
      const c: MockCommit = {
        sha: newSha(subject),
        parents: [r.branches[wt.branch]],
        author: str("authorName") || (who ? `${who[0].toUpperCase()}${who.slice(1)} (agent)` : "Demo Admin"),
        email: str("authorEmail") || (who ? `${who}-agent@gateway.local` : "admin@gateway.local"),
        epoch: Math.floor(Date.now() / 1000),
        subject,
        body: rest.join("\n").trim() || null,
        files: wt.resources
          .filter((res) => res.status !== "SAME" && res.status !== "ONLY_IN_LIVE")
          .map((res) => ({ path: `${res.relativePath}/${res.payloadFile}`, status: res.live === null ? "ADDED" : "MODIFIED", old: res.live, new: res.wt })),
      };
      r.commits.unshift(c);
      r.branches[wt.branch] = c.sha;
      wt.headSha = c.sha;
      wt.dirtyCount = 0;
      if (wt.agent) {
        wt.agent.updated = c.epoch;
        if (b.markReady === true) wt.agent.status = "READY";
      }
      return ok(`[${wt.branch} ${c.sha.slice(0, 7)}] ${subject}`, { detail: b.markReady === true ? "Worktree marked READY for review" : null });
    }

    case "/agent/worktree/renew-lease": {
      const wt = r.worktrees.find((w) => w.path === str("worktreePath"));
      if (!wt) return fail("Worktree not found");
      if (wt.agent) wt.agent.leaseExpiresEpochSeconds = Math.floor(Date.now() / 1000) + 7200;
      return ok(`Lease renewed for '${wt.name}'`);
    }

    case "/agent/worktree/preview/delete": {
      const wtPath = str("worktreePath");
      const key = `${r.id}::${wtPath}`;
      const list = world.visualPreviews[key] || [];
      const id = str("id");
      if (id) {
        const next = list.filter((c) => c.id !== id);
        world.visualPreviews[key] = next;
        return ok(`Deleted visual preview '${id}'`);
      }
      world.visualPreviews[key] = [];
      return ok("Cleared visual previews for worktree");
    }

    case "/agent/worktree/approve": {
      const wt = r.worktrees.find((w) => w.path === str("worktreePath"));
      if (!wt) return fail("Worktree not found");
      const expected = str("expectedSha").trim();
      const head = wt.branch ? r.branches[wt.branch] : wt.headSha;
      if (expected && expected !== head) {
        return { ok: false, message: "Worktree HEAD changed since review", code: "STALE_REVISION", detail: null, rescanned: false, activeDesigners: null, blockedPaths: null };
      }
      if (wt.agent) {
        wt.agent.approvedSha = head;
        wt.agent.approvedBy = "admin";
        wt.agent.approvedEpochSeconds = Math.floor(Date.now() / 1000);
        wt.agent.approvedBaseSha = headSha(r);
      }
      return ok(`Approved commit ${head.slice(0, 7)}`);
    }

    case "/agent/worktree/promote": {
      const wt = r.worktrees.find((w) => w.path === str("worktreePath"));
      if (!wt) return fail("Worktree not found");
      const mode = str("mode");
      const cleanup = b.cleanup === true;
      const expectedSha = str("expectedSha").trim();
      const label = wt.agent?.task || wt.name;
      if (mode === "merge") {
        const head = wt.branch ? r.branches[wt.branch] : wt.headSha;
        if (!wt.agent?.approvedSha) {
          return { ok: false, message: "Approve this commit before merging to live", code: "NOT_APPROVED", detail: null, rescanned: false, activeDesigners: null, blockedPaths: null };
        }
        if ((expectedSha && expectedSha !== head) || wt.agent.approvedSha !== head) {
          return { ok: false, message: "Approval does not match current HEAD", code: "STALE_REVISION", detail: null, rescanned: false, activeDesigners: null, blockedPaths: null };
        }
      }
      const g = designerGuard(force, `Promoting '${label}' (${mode})`);
      if (g) return g;
      const release = () => {
        r.worktrees = r.worktrees.filter((w) => w !== wt);
      };

      if (mode === "import") {
        const n = importResources(r, wt);
        if (n === 0) return ok("Nothing to import — worktree already matches live");
        return ok(`Imported ${n} resource(s) from '${label}' into the live Gateway`, { rescanned: true, detail: "Review and commit them in Changes." });
      }
      if (!wt.branch) return fail("Worktree is on a detached HEAD");
      if (wt.dirtyCount > 0) return fail(`'${wt.name}' has ${wt.dirtyCount} uncommitted change(s)`, "Commit them in the worktree before promoting.");

      if (mode === "merge") {
        const src = r.branches[wt.branch];
        const into = r.current || "HEAD";
        if (reachable(r, headSha(r)).has(src)) return ok("Already up to date.");
        const tw = threeWay(r, src, wt.branch);
        if (tw.conflicts.length > 0) {
          r.merge = { source: wt.branch, sourceSha: src, into, conflicts: tw.conflicts, files: tw.files, worktreePath: wt.path, cleanup };
          return conflictResponse(r, wt.branch);
        }
        const changed = wt.resources.filter((res) => res.status === "MODIFIED" || res.status === "ONLY_IN_WORKTREE");
        const files = changed.map((res) => ({
          path: `${res.relativePath}/${res.payloadFile}`,
          status: res.live === null ? "ADDED" : "MODIFIED",
          old: res.live,
          new: res.wt,
        }));
        newCommit(r, `Merge branch '${wt.branch}' into ${into}`, wt.agent ? `Agent: ${wt.agent.agentName}\nTask: ${wt.agent.task}` : null, files, [headSha(r), src]);
        changed.forEach((res) => {
          res.live = res.wt;
          res.status = "SAME";
        });
        if (wt.agent) {
          wt.agent.status = "MERGED";
          wt.agent.updated = Math.floor(Date.now() / 1000);
        }
        if (cleanup) release();
        return ok(`Merged '${wt.branch}' into ${into}`, {
          rescanned: true,
          detail: `${files.length} resource(s) updated on the live Gateway${cleanup ? " · worktree removed" : ""}`,
        });
      }
      if (mode === "switch") {
        const branch = wt.branch;
        if (cleanup) release();
        else wt.branch = null; // worktree keeps its commit, detached, so the branch can move to live
        r.current = branch;
        r.detachedSha = null;
        return ok(`Switched live Gateway to '${branch}'`, { rescanned: true, detail: cleanup ? "Worktree removed" : "Worktree detached at its last commit" });
      }
      return fail(`Unknown promote mode '${mode}'`);
    }

    case "/conflicts/resolve": {
      const m = r.merge;
      if (!m) return fail("No merge in progress");
      const p = str("path");
      const c = m.conflicts.find((x) => x.path === p);
      if (!c) return fail(`'${p}' is not in conflict`);
      const strategy = str("strategy").toUpperCase();
      const content = strategy === "OURS" ? c.ours : strategy === "THEIRS" ? c.theirs : strategy === "MANUAL" ? str("content") : undefined;
      if (content === undefined) return fail(`Unknown strategy '${strategy}'`);
      m.conflicts = m.conflicts.filter((x) => x !== c);
      if (content !== c.ours) m.files.push({ path: p, status: c.ours === null ? "ADDED" : "MODIFIED", old: c.ours, new: content });
      return ok(`Resolved ${p.split("/").slice(-2).join("/")}`, {
        detail: m.conflicts.length ? `${m.conflicts.length} conflict(s) remaining` : "All conflicts resolved — ready to Complete Merge",
        rescanned: true,
      });
    }

    case "/conflicts/complete": {
      const m = r.merge;
      if (!m) return fail("No merge in progress");
      if (m.conflicts.length > 0) return conflictResponse(r, m.source);
      const g = designerGuard(force, "Completing the merge");
      if (g) return g;
      const subject = str("message").trim() || `Merge branch '${m.source}' into ${m.into}`;
      const wt = m.worktreePath ? r.worktrees.find((w) => w.path === m.worktreePath) : undefined;
      newCommit(r, subject, wt?.agent ? `Agent: ${wt.agent.agentName}\nTask: ${wt.agent.task}\nConflicts resolved in Git Studio.` : "Conflicts resolved in Git Studio.", m.files, [headSha(r), m.sourceSha]);
      if (wt) {
        wt.resources.forEach((res) => {
          const merged = m.files.find((f) => f.path === `${res.relativePath}/${res.payloadFile}`);
          if (merged) res.live = merged.new;
          res.status = res.live === res.wt ? "SAME" : res.live === null ? "ONLY_IN_WORKTREE" : res.wt === null ? "ONLY_IN_LIVE" : "MODIFIED";
        });
        if (wt.agent) {
          wt.agent.status = "MERGED";
          wt.agent.updated = Math.floor(Date.now() / 1000);
        }
        if (m.cleanup) r.worktrees = r.worktrees.filter((w) => w !== wt);
      }
      r.merge = null;
      return ok(`Merged '${m.source}' into ${m.into}`, { rescanned: true, detail: `${m.files.length} file(s) updated on the live Gateway` });
    }

    case "/conflicts/abort": {
      const m = r.merge;
      if (!m) return fail("No merge in progress");
      const g = designerGuard(force, "Aborting the merge");
      if (g) return g;
      r.merge = null;
      return ok(`Merge of '${m.source}' aborted`, { rescanned: true, detail: `${m.into} restored to its pre-merge state.` });
    }

    default:
      return fail(`Mock POST route not implemented: ${path}`);
  }
}

const mockApi: MockApiHandler = {
  async get<T>(path: string, params?: Params): Promise<T> {
    await sleep();
    return clone(handleGet(path, params || {})) as T;
  },
  async post<T>(path: string, body: Record<string, unknown>): Promise<T> {
    await sleep(220, 600);
    return clone(handlePost(path, body)) as unknown as T;
  },
};

/** Installs the mock as window.__IGS_MOCK_API__ (picked up by src/api/gitApi.ts). */
export function installMockGateway(): void {
  window.__IGS_MOCK_API__ = mockApi;
}

/** Demo controls used by the standalone preview panel. */
export function connectedDesignerCount(): number {
  return world.designers.length;
}

export function toggleDesigners(): number {
  world.designers = world.designers.length ? [] : clone(DESIGNERS);
  return world.designers.length;
}

export function resetMockWorld(): void {
  world = createWorld();
}

/**
 * Starts the Claude worktree merge on the live branch, which conflicts with `main`
 * (AlarmBanner height 52 vs 56, colour vs kpiRefreshMs, resource.json signatures).
 */
export function startDemoMergeConflict(): string {
  const r = world.repos[0];
  if (r.merge) return `Merge of '${r.merge.source}' already in progress`;
  const resp = handlePost("/branch/merge", { repoId: r.id, sourceBranch: "agent/claude/alarm-banner-kpi", force: true }) as ActionResponse;
  return resp.message;
}
