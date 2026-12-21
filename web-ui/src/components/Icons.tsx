import React from "react";

interface IconProps {
  size?: number;
  className?: string;
}

const baseProps = (size: number, className?: string) => ({
  width: size,
  height: size,
  viewBox: "0 0 16 16",
  fill: "none",
  stroke: "currentColor",
  strokeWidth: 1.5,
  strokeLinecap: "round" as const,
  strokeLinejoin: "round" as const,
  className: className ? `igs-icon ${className}` : "igs-icon",
  "aria-hidden": true,
});

export const IconGitBranch: React.FC<IconProps> = ({ size = 14, className }) => (
  <svg {...baseProps(size, className)}>
    <circle cx="4.5" cy="3.5" r="1.75" />
    <circle cx="4.5" cy="12.5" r="1.75" />
    <circle cx="11.5" cy="5.5" r="1.75" />
    <path d="M4.5 5.25v5.5M11.5 7.25c0 2.5-1.5 3.5-5.25 3.5" />
  </svg>
);

export const IconGitCommit: React.FC<IconProps> = ({ size = 14, className }) => (
  <svg {...baseProps(size, className)}>
    <circle cx="8" cy="8" r="2.75" />
    <path d="M1.5 8h3.75M10.75 8h3.75" />
  </svg>
);

export const IconGitMerge: React.FC<IconProps> = ({ size = 14, className }) => (
  <svg {...baseProps(size, className)}>
    <circle cx="4.5" cy="3.5" r="1.75" />
    <circle cx="4.5" cy="12.5" r="1.75" />
    <circle cx="11.5" cy="10.5" r="1.75" />
    <path d="M4.5 5.25v5.5M4.5 5.25c0 2.5 1.8 4.2 5.25 5" />
  </svg>
);

export const IconWorktree: React.FC<IconProps> = ({ size = 14, className }) => (
  <svg {...baseProps(size, className)}>
    <path d="M2 4.5h4.2l1.2 1.4H14v6.6a1 1 0 0 1-1 1H3a1 1 0 0 1-1-1v-8z" />
    <path d="M6.5 9.5h3M8 8v3" />
  </svg>
);

export const IconTag: React.FC<IconProps> = ({ size = 14, className }) => (
  <svg {...baseProps(size, className)}>
    <path d="M2.2 8.2V2.8a.6.6 0 0 1 .6-.6h5.4l5.4 5.4a.8.8 0 0 1 0 1.1l-4.9 4.9a.8.8 0 0 1-1.1 0L2.2 8.2z" />
    <circle cx="5.5" cy="5.5" r="1" fill="currentColor" stroke="none" />
  </svg>
);

export const IconLock: React.FC<IconProps> = ({ size = 13, className }) => (
  <svg {...baseProps(size, className)}>
    <rect x="3.5" y="7" width="9" height="6.5" rx="1.2" />
    <path d="M5.5 7V5a2.5 2.5 0 0 1 5 0v2" />
  </svg>
);

export const IconUnlock: React.FC<IconProps> = ({ size = 13, className }) => (
  <svg {...baseProps(size, className)}>
    <rect x="3.5" y="7" width="9" height="6.5" rx="1.2" />
    <path d="M5.5 7V5a2.5 2.5 0 0 1 4.7-1.2" />
  </svg>
);

export const IconRefresh: React.FC<IconProps> = ({ size = 14, className }) => (
  <svg {...baseProps(size, className)}>
    <path d="M13.5 8a5.5 5.5 0 1 1-1.4-3.7" />
    <path d="M13.5 2.5v2.8h-2.8" />
  </svg>
);

export const IconArrowDown: React.FC<IconProps> = ({ size = 14, className }) => (
  <svg {...baseProps(size, className)}>
    <path d="M8 2.5v10M4 8.5l4 4 4-4" />
  </svg>
);

export const IconArrowUp: React.FC<IconProps> = ({ size = 14, className }) => (
  <svg {...baseProps(size, className)}>
    <path d="M8 13.5v-10M4 7.5l4-4 4 4" />
  </svg>
);

export const IconCloudSync: React.FC<IconProps> = ({ size = 14, className }) => (
  <svg {...baseProps(size, className)}>
    <path d="M4.5 11.5h7.2a2.5 2.5 0 0 0 .5-4.95A3.8 3.8 0 0 0 4.9 5.3 2.8 2.8 0 0 0 4.5 11.5z" />
    <path d="M8 7.5v3.5M6.5 9.5L8 11l1.5-1.5" />
  </svg>
);

export const IconPlus: React.FC<IconProps> = ({ size = 14, className }) => (
  <svg {...baseProps(size, className)}>
    <path d="M8 3v10M3 8h10" />
  </svg>
);

export const IconMinus: React.FC<IconProps> = ({ size = 14, className }) => (
  <svg {...baseProps(size, className)}>
    <path d="M3 8h10" />
  </svg>
);

export const IconTrash: React.FC<IconProps> = ({ size = 14, className }) => (
  <svg {...baseProps(size, className)}>
    <path d="M3 4.5h10M6 4.5V3h4v1.5M4.5 4.5l.6 8.5h5.8l.6-8.5" />
  </svg>
);

export const IconUndo: React.FC<IconProps> = ({ size = 14, className }) => (
  <svg {...baseProps(size, className)}>
    <path d="M4 6H2v-2M2.5 6a5.5 5.5 0 1 1 1.5 6.3" />
  </svg>
);

export const IconCheck: React.FC<IconProps> = ({ size = 14, className }) => (
  <svg {...baseProps(size, className)}>
    <path d="M3 8.5l3.2 3.2L13 4.5" />
  </svg>
);

export const IconAlert: React.FC<IconProps> = ({ size = 14, className }) => (
  <svg {...baseProps(size, className)}>
    <path d="M8 2.2l6.2 11H1.8L8 2.2z" />
    <path d="M8 6.3v3.2" />
    <circle cx="8" cy="11.4" r="0.65" fill="currentColor" stroke="none" />
  </svg>
);

export const IconShield: React.FC<IconProps> = ({ size = 14, className }) => (
  <svg {...baseProps(size, className)}>
    <path d="M8 2l5 2v4c0 3.2-2.1 5.2-5 6-2.9-.8-5-2.8-5-6V4l5-2z" />
  </svg>
);

export const IconSun: React.FC<IconProps> = ({ size = 14, className }) => (
  <svg {...baseProps(size, className)}>
    <circle cx="8" cy="8" r="2.75" />
    <path d="M8 1.5v1.5M8 13v1.5M1.5 8H3M13 8h1.5M3.4 3.4l1.1 1.1M11.5 11.5l1.1 1.1M12.6 3.4l-1.1 1.1M4.5 11.5l-1.1 1.1" />
  </svg>
);

export const IconMoon: React.FC<IconProps> = ({ size = 14, className }) => (
  <svg {...baseProps(size, className)}>
    <path d="M13 9.8A5.4 5.4 0 0 1 6.2 3a5.5 5.5 0 1 0 6.8 6.8z" />
  </svg>
);

export const IconCopy: React.FC<IconProps> = ({ size = 13, className }) => (
  <svg {...baseProps(size, className)}>
    <rect x="5.5" y="5.5" width="8" height="8" rx="1.2" />
    <path d="M10.5 5.5V3.7a1.2 1.2 0 0 0-1.2-1.2H3.7a1.2 1.2 0 0 0-1.2 1.2v5.6a1.2 1.2 0 0 0 1.2 1.2h1.8" />
  </svg>
);

export const IconSearch: React.FC<IconProps> = ({ size = 14, className }) => (
  <svg {...baseProps(size, className)}>
    <circle cx="7" cy="7" r="4.5" />
    <path d="M10.5 10.5L14 14" />
  </svg>
);

export const IconClose: React.FC<IconProps> = ({ size = 14, className }) => (
  <svg {...baseProps(size, className)}>
    <path d="M4 4l8 8M12 4l-8 8" />
  </svg>
);

export const IconChevronRight: React.FC<IconProps> = ({ size = 13, className }) => (
  <svg {...baseProps(size, className)}>
    <path d="M6 3.5L10.5 8 6 12.5" />
  </svg>
);

export const IconChevronDown: React.FC<IconProps> = ({ size = 13, className }) => (
  <svg {...baseProps(size, className)}>
    <path d="M3.5 6L8 10.5 12.5 6" />
  </svg>
);

export const IconUsers: React.FC<IconProps> = ({ size = 14, className }) => (
  <svg {...baseProps(size, className)}>
    <circle cx="6" cy="5.5" r="2.2" />
    <path d="M2 13c0-2.1 1.8-3.5 4-3.5s4 1.4 4 3.5" />
    <circle cx="11.5" cy="6.2" r="1.6" />
    <path d="M11.2 9.6c1.6.2 2.8 1.2 2.8 2.9" />
  </svg>
);

export const IconFile: React.FC<IconProps> = ({ size = 13, className }) => (
  <svg {...baseProps(size, className)}>
    <path d="M4 2h5.2L12.5 5.3V14H4V2z" />
    <path d="M9 2v3.5h3.5" />
  </svg>
);

export const IconFolder: React.FC<IconProps> = ({ size = 13, className }) => (
  <svg {...baseProps(size, className)}>
    <path d="M2 4.2h4.2l1.2 1.3H14v7.3a1 1 0 0 1-1 1H3a1 1 0 0 1-1-1V4.2z" />
  </svg>
);

export const IconImport: React.FC<IconProps> = ({ size = 14, className }) => (
  <svg {...baseProps(size, className)}>
    <path d="M8 2.5v7.5M5 7l3 3 3-3" />
    <path d="M2.5 11.5v1.5a1 1 0 0 0 1 1h9a1 1 0 0 0 1-1v-1.5" />
  </svg>
);

export const IconStash: React.FC<IconProps> = ({ size = 14, className }) => (
  <svg {...baseProps(size, className)}>
    <rect x="2" y="3" width="12" height="3.2" rx="0.8" />
    <path d="M3 6.2v6.8a1 1 0 0 0 1 1h8a1 1 0 0 0 1-1V6.2" />
    <path d="M6.2 9.2h3.6" />
  </svg>
);

export const IconTerminal: React.FC<IconProps> = ({ size = 14, className }) => (
  <svg {...baseProps(size, className)}>
    <rect x="1.8" y="2.5" width="12.4" height="11" rx="1.5" />
    <path d="M4.5 6.2L6.8 8 4.5 9.8M8 10h3" />
  </svg>
);

export const IconSpark: React.FC<IconProps> = ({ size = 14, className }) => (
  <svg {...baseProps(size, className)}>
    <path d="M8.5 1.8L3.5 9h4l-.5 5.2L12.5 7h-4l0-5.2z" />
  </svg>
);

export const IconCherryPick: React.FC<IconProps> = ({ size = 14, className }) => (
  <svg {...baseProps(size, className)}>
    <circle cx="5.2" cy="11.5" r="2.2" />
    <circle cx="11" cy="10.8" r="2.2" />
    <path d="M5.5 9.3C6 6 8 4 10.5 2.5M10.6 8.6C10.5 6 10.4 4.2 10.5 2.5" />
  </svg>
);

export const IconSidebar: React.FC<IconProps> = ({ size = 14, className }) => (
  <svg {...baseProps(size, className)}>
    <rect x="2" y="2.75" width="12" height="10.5" rx="1.5" />
    <path d="M6 2.75v10.5" />
  </svg>
);

export const IconPlug: React.FC<IconProps> = ({ size = 14, className }) => (
  <svg {...baseProps(size, className)}>
    <path d="M6 1.75v3M10 1.75v3M4.25 4.75h7.5v2.5a3.75 3.75 0 0 1-7.5 0v-2.5zM8 11v3.25" />
  </svg>
);

export const IconBot: React.FC<IconProps> = ({ size = 14, className }) => (
  <svg {...baseProps(size, className)}>
    <rect x="2.75" y="5" width="10.5" height="8" rx="2" />
    <path d="M8 2.25V5M6 8.5v.5M10 8.5v.5M6.25 11h3.5" />
  </svg>
);

export const IconRestore: React.FC<IconProps> = ({ size = 14, className }) => (
  <svg {...baseProps(size, className)}>
    <path d="M2.5 8a5.5 5.5 0 1 0 1.6-3.9" />
    <path d="M2.5 2.5v3h3" />
    <path d="M8 5.25V8l2 1.25" />
  </svg>
);

export const IconArrowLeft: React.FC<IconProps> = ({ size = 14, className }) => (
  <svg {...baseProps(size, className)}>
    <path d="M13 8H3.5M7.5 4 3.5 8l4 4" />
  </svg>
);

export const IconKey: React.FC<IconProps> = ({ size = 14, className }) => (
  <svg {...baseProps(size, className)}>
    <circle cx="5" cy="10.5" r="2.75" />
    <path d="M7 8.5 13 2.5M11 4.5l1.75 1.75M9.5 6l1.5 1.5" />
  </svg>
);

export const IconExternal: React.FC<IconProps> = ({ size = 14, className }) => (
  <svg {...baseProps(size, className)}>
    <path d="M9.5 2.5h4v4M13.5 2.5 7.5 8.5" />
    <path d="M12 9.5v3a1 1 0 0 1-1 1H3.5a1 1 0 0 1-1-1V5a1 1 0 0 1 1-1h3" />
  </svg>
);

export const IconPullRequest: React.FC<IconProps> = ({ size = 14, className }) => (
  <svg {...baseProps(size, className)}>
    <circle cx="4" cy="3.5" r="1.75" />
    <circle cx="4" cy="12.5" r="1.75" />
    <circle cx="12" cy="12.5" r="1.75" />
    <path d="M4 5.25v5.5M12 10.75V6a2 2 0 0 0-2-2H7.5M9 2.5 7.5 4 9 5.5" />
  </svg>
);
