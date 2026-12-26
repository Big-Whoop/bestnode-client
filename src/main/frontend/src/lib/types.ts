/** The client's API, as `UiApi` and `ConnectionState` on the Java side define it. */

export interface EngineView {
  /** Its key in the configuration (F23): generated, in the API's routes, never shown. */
  key: string;
  /** The name its owner gave it (F23), or null to follow the engine's UCI name. */
  displayName: string | null;
  /** The name it is shown and announced under (F23): the display name, else the UCI name, else the file name. */
  shownName: string;
  /** The default name it shares with another engine of this client, if any (F23). */
  collidesWith: string | null;
  enabled: boolean;
  command: string;
  arguments: string[];
  workingDirectory: string | null;
  options: Record<string, string>;
  idName: string | null;
  idAuthor: string | null;
  /** What a tournament may ask of it: `MultiPV 500`, `Ponder`, `Chess960`; empty until the engine was read. */
  capabilities?: string[];
  /** The games it plays now. */
  games: number;
  /** The engine's own defaults of `Threads` and `Hash` (MB), once it was read; null otherwise. */
  defaultThreads?: number | null;
  defaultHashMb?: number | null;
  /** When it joins tournaments by itself (F21); off when never set. */
  autoJoin?: AutoJoin;
  /** Where the measurement of what one of its games uses stands (F22). */
  footprint: FootprintView;
  /** The catalogue entry it was installed from (F25); null for an engine added by hand. */
  catalogue?: CatalogueEntry | null;
}

/** What a catalogue engine was installed from (F25). */
export interface CatalogueEntry {
  id: string;
  version: string;
  build: string | null;
  /** The command of the version before the last update, null before one. */
  previous: string | null;
  previousVersion: string | null;
}

export type InstallState = 'queued' | 'downloading' | 'unpacking' | 'testing' | 'done' | 'failed';

/** A catalogue engine's last job (F25). */
export interface InstallView {
  order: number;
  id: string;
  kind: 'install' | 'update' | 'step-back';
  state: InstallState;
  build: string | null;
  bytes: number;
  total: number;
  key: string | null;
  failure: string | null;
}

/** A catalogue engine as this machine sees it (F25). */
export interface CatalogueView {
  id: string;
  name: string;
  version: string;
  description: string;
  licence: string;
  licenceUrl: string;
  source: string;
  recommended: boolean;
  /** The build this machine would get; null when none runs here. */
  build: string | null;
  size: number;
  installedKey: string | null;
  installedVersion: string | null;
  updatable: boolean;
  job: InstallView | null;
}

export type Share = 'little' | 'half' | 'most';

/** Whether the client starts at login (F25). */
export interface LoginItem {
  available: boolean;
  enabled: boolean;
  reason: string | null;
  location: string | null;
}

/** Where the client's self-update stands (F25, server ADR 0041). */
export type UpdateState =
  | 'current'
  | 'checking'
  | 'available'
  | 'downloading'
  | 'ready'
  | 'installing'
  | 'needs-installer'
  | 'next-start'
  | 'undone'
  | 'failed';

/** What a server told of its scheduled update (F27); the client keeps it until reconnectAt. */
export interface MaintenanceNotice {
  /** The id of the server that sent it. */
  server: string;
  phase: 'scheduled' | 'free' | 'update';
  /** T, when the server updates. */
  at: string;
  /** The client version the server needs from T, or null. */
  client: string | null;
  /** T + 2 min: the client connects to that server again from then on. */
  reconnectAt: string;
}

export interface MaintenanceView {
  notice: MaintenanceNotice | null;
}

/** The installation's own Java, older than the newest release's (server ADR 0069). */
export interface OutdatedJava {
  running: string;
  latest: string;
  /** The AppImage was replaced: the newer Java runs from the next start. */
  nextStart: boolean;
}

export interface UpdateView {
  java: OutdatedJava | null;
  version: string;
  /** Whether this client can install updates: started by the installation's launcher. */
  installable: boolean;
  /** Why it does not check, null when it does. */
  checking: string | null;
  lastCheck: string | null;
  /** The newest version, when newer than this one. */
  latest: string | null;
  notes: string | null;
  state: UpdateState;
  failure: string | null;
  /** The running games an install waits for. */
  runningGames: number;
  automatic: boolean;
  /** The version "Use previous version" returns to; "bundled" for the installation's own. */
  previous: string | null;
  undone: { version: string; reason: string } | null;
  /** When this version started after an update. */
  updatedAt: string | null;
  installers: string | null;
  bytes: number;
  total: number;
}

/** What the setup wizard starts from (F25). */
export interface SetupView {
  hostName: string;
  defaultServer: string | null;
  firstRun: boolean;
  connectAtStart: string | null;
  share: Share | null;
  shares: Record<Share, { threads: number; memoryGb: number | null; autoJoinPercent: number }>;
  loginItem: LoginItem;
}

/** What one game of an engine uses, as the client measured it (F22). */
export interface FootprintView {
  /** stale: measured for another configuration or file; missing: never measured. */
  state: 'measured' | 'measuring' | 'stale' | 'missing' | 'failed';
  threads: number | null;
  memoryMb: number | null;
  measuredAt: string | null;
  /** The memory is the configured Hash plus 64 MB, not a measurement (not Linux). */
  estimated: boolean;
  /** Why the last measurement failed. */
  failure: string | null;
}

/** What one game of an engine costs, as the server learns it. */
export interface Footprint {
  threads: number;
  memoryMb: number;
}

/** An engine's auto-join criteria (F21): an empty list or null means any. */
export interface AutoJoin {
  enabled: boolean;
  variants: string[];
  minSecondsPerSide: number | null;
  maxSecondsPerSide: number | null;
  maxMultiPv: number | null;
  ponder: 'any' | 'on' | 'off' | null;
  formats: string[];
  maxGames: number | null;
  owners: string[];
  /** Whether it joins tournaments with a fixed time per move (F35); null or absent means yes. */
  moveTime?: boolean | null;
}

export interface ServerView {
  id: string;
  url: string;
  name: string | null;
  tokenSet: boolean;
  connectTimeout: string;
}

export type AutoJoinPick = 'first' | 'round-robin' | 'random';

/** The hard limits as set; null means automatic (F22). */
export interface Limits {
  announced: number | null;
  threads: number | null;
  memoryGb: number | null;
  autoJoinPercent: number | null;
  autoJoinPick: AutoJoinPick | null;
}

/** The machine (F20) and the hard limits that apply on it, automatic ones resolved (F22). */
export interface MachineView {
  physicalCores: number | null;
  logicalCpus: number;
  memoryMb: number;
  threads: number;
  limitMemoryMb: number;
  autoJoinPercent: number;
  autoJoinPick: AutoJoinPick;
  shareThreads: number;
  shareMemoryMb: number;
  /** The processor's name, null where the system does not tell it (F25). */
  processor?: string | null;
  os?: 'linux' | 'windows' | 'macos' | 'other';
  arch?: 'x86-64' | 'arm64' | 'other';
  /** Instruction set levels and features: x86-64-v3, avx512-vnni, arm64-dotprod … (F25). */
  features?: string[];
  /** Whether the client runs in a container: CPUs and memory are then what the container may use (F31). */
  container?: boolean;
}

/** The measurement that runs (F22). */
export interface Measuring {
  engine: string;
  number: number;
  total: number;
}

export interface Settings {
  file: string;
  engines: EngineView[];
  limits: Limits;
  servers: ServerView[];
  /** The server the client connects to after start, null for none (F25). */
  connectAtStart: string | null;
  ui: { port: number; address: string; loopback: boolean };
  machine: MachineView;
  /** The measurement that runs, null while none does (F22). */
  measuring: Measuring | null;
  /** The configuration is locked because the client is connected (F22). */
  locked: boolean;
  /** The client shows its icon in the tray or menu bar (F29). */
  tray?: boolean;
  /** The language of the web UI and the tray menu, null for Automatic (F48). */
  language?: string | null;
  /** While connected, the limits may still be changed: the server speaks protocol 0.17 (F44). */
  limitsChangeable?: boolean;
  /** The limits in force on the server while connected, null offline (F44). */
  inForce?: ResolvedLimits | null;
  /** The lowering pending there, null for none (F44). */
  lowering?: PendingLowering | null;
}

/** Limits as the server knows them, automatic values resolved (F22). */
export interface ResolvedLimits {
  threads: number;
  memoryMb: number;
  autoJoinPercent: number;
  autoJoinPick?: AutoJoinPick | null;
}

/** When a lowering of the limits takes effect (F44). */
export type LoweringWhen = 'now' | 'after-games' | 'after-tournaments';

/** A lowering of the limits that waits (F44). */
export interface PendingLowering {
  /** The limits it lowers to. */
  limits: ResolvedLimits;
  when: 'after-games' | 'after-tournaments';
  /** The names of the tournaments it waits for. */
  tournaments: string[];
  /** The limits before it. */
  from: ResolvedLimits;
}

/** A running game a lowering may end (F44). */
export interface ImpactGame {
  gameId: string;
  tournamentId: string | null;
  tournament: string | null;
  round: string | null;
  white: string;
  black: string;
  started: string | null;
  /** What it uses on this client. */
  cost: Footprint;
  /** What it uses of the auto-join share. */
  autoCost: Footprint;
  /** Both seats play on this client: it is aborted and played again. */
  bothSeats: boolean;
  /** It ends anyway: its entry is withdrawn. */
  forced: boolean;
}

/** A tournament entry a lowering withdraws (F44). */
export interface ImpactEntry {
  tournamentId: string;
  tournament: string;
  engine: string;
  gamesLeft: number;
}

/** What one choice of a lowering costs (F44). */
export interface ImpactChoice {
  games: ImpactGame[];
  entries: ImpactEntry[];
  tournaments: { id: string; name: string }[];
  /** At least this must be freed now. */
  free?: Footprint | null;
  /** At least this of the auto-join share must be freed now. */
  autoFree?: Footprint | null;
}

/** The server's answer to a check of lower limits (F44). */
export interface LimitsImpact {
  requestId: string;
  limits: ResolvedLimits;
  /** Whether the lowering needs a choice: what is committed does not fit it. */
  lowering: boolean;
  committed?: {
    inUse: Footprint;
    reserved: Footprint;
    autoInUse: Footprint;
    autoReserved: Footprint;
    games: number;
    reservations: number;
  } | null;
  now?: ImpactChoice | null;
  afterGames?: ImpactChoice | null;
  afterTournaments?: ImpactChoice | null;
  refused?: string | null;
}

export type OptionType = 'check' | 'spin' | 'combo' | 'button' | 'string';

export interface OptionView {
  name: string;
  type: OptionType;
  defaultValue: string | null;
  min: number | null;
  max: number | null;
  vars: string[];
  tournament: boolean;
}

export interface OptionsView {
  idName: string;
  idAuthor: string;
  options: OptionView[];
  configured: Record<string, string>;
  unknown: string[];
}

export type Phase = 'OFFLINE' | 'AUTHORIZING' | 'CONNECTING' | 'CONNECTED' | 'DISCONNECTING' | 'REFUSED' | 'LOST' | 'RECONNECTING';

export interface ConnectionState {
  server: string | null;
  phase: Phase;
  since: string;
  software: string | null;
  protocol: string | null;
  code: number | null;
  /** Why the connection is refused, lost or offline; while reconnecting the last error. */
  reason: string | null;
  /** While reconnecting: the attempt that runs or comes next, from 1. */
  attempt?: number | null;
  /** While reconnecting: when the next attempt starts; null while one runs. */
  nextAttempt?: string | null;
  /** Once connected: the name the client plays under, `username/client` (F05). */
  account?: string | null;
  /** While authorizing: the code the user approves in the browser on the server's site (F05). */
  authorization?: Authorization | null;
}

export interface Authorization {
  userCode: string;
  verificationUri: string;
  verificationUriComplete: string;
  expiresAt: string;
}

export interface GameView {
  gameId: string;
  color: 'white' | 'black';
  engine: string;
  opponent: string | null;
  tournament: string | null;
  round: string | null;
  timeControl: { initialMs: number; incrementMs: number } | null;
  since: string;
  moves: number;
  whiteMs: number | null;
  blackMs: number | null;
  url: string;
  /** What the engine's seat costs this client (F22), null when not measured. */
  footprint: Footprint | null;
  /** The engine's entry joined the tournament by itself (F22). */
  auto: boolean;
  /** Since when an admin's pause on the server holds the game (F24); the engine stays loaded. */
  heldSince?: string | null;
}

/** What the running games use, against the limits (F22). */
export interface Load {
  threads: number;
  memoryMb: number;
  autoThreads: number;
  autoMemoryMb: number;
  maxThreads: number;
  maxMemoryMb: number;
  shareThreads: number;
  shareMemoryMb: number;
}

export interface LogLine {
  time: string;
  level: string;
  logger: string;
  message: string;
}

export interface FileEntry {
  name: string;
  path: string;
  directory: boolean;
  executable: boolean;
  size: number;
}

export interface FilesView {
  path: string;
  parent: string | null;
  entries: FileEntry[];
}
