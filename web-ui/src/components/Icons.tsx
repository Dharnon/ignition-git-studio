import React from "react";

export {
  GitBranchIcon as IconGitBranch,
  GitCommitIcon as IconGitCommit,
  GitMergeIcon as IconGitMerge,
  TreeStructureIcon as IconWorktree,
  TagIcon as IconTag,
  LockSimpleIcon as IconLock,
  LockSimpleOpenIcon as IconUnlock,
  ArrowClockwiseIcon as IconRefresh,
  ArrowDownIcon as IconArrowDown,
  ArrowUpIcon as IconArrowUp,
  CloudArrowUpIcon as IconCloudSync,
  PlusIcon as IconPlus,
  MinusIcon as IconMinus,
  TrashIcon as IconTrash,
  ArrowUUpLeftIcon as IconUndo,
  CheckIcon as IconCheck,
  WarningIcon as IconAlert,
  ShieldIcon as IconShield,
  SunIcon as IconSun,
  MoonIcon as IconMoon,
  CopyIcon as IconCopy,
  MagnifyingGlassIcon as IconSearch,
  XIcon as IconClose,
  CaretRightIcon as IconChevronRight,
  CaretDownIcon as IconChevronDown,
  UsersIcon as IconUsers,
  FileIcon as IconFile,
  FolderIcon as IconFolder,
  DownloadSimpleIcon as IconImport,
  ArchiveIcon as IconStash,
  TerminalIcon as IconTerminal,
  ArrowsClockwiseIcon as IconSync,
  GitForkIcon as IconCherryPick,
  PlugIcon as IconPlug,
  RobotIcon as IconBot,
  ClockCounterClockwiseIcon as IconRestore,
  ArrowLeftIcon as IconArrowLeft,
  KeyIcon as IconKey,
  ArrowSquareOutIcon as IconExternal,
  GitPullRequestIcon as IconPullRequest,
  ArrowRightIcon as IconArrowRight,
  EyeIcon as IconEye,
  DesktopIcon as IconDesktop,
  DeviceMobileIcon as IconMobile,
  ColumnsIcon as IconColumns,
  SlidersHorizontalIcon as IconSliders,
  ImageIcon as IconImage,
} from "@phosphor-icons/react";

export const IconSidebar = ({ size = 16, collapsed = false }) => (
  <svg width={size} height={size} viewBox="0 0 16 16" fill="none" stroke="currentColor" strokeWidth="1.25" aria-hidden="true">
    <rect x="1" y="2" width="14" height="12" rx="3" />
    <path d={collapsed ? "M11 5v6" : "M5 5v6"} strokeLinecap="round" />
  </svg>
);
