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
  /** Games at once (F20); null for no cap of its own. */
  parallel: number | null;
  /** The games it plays now. */
  games: number;
  /** The engine's own defaults of `Threads` and `Hash` (MB), once it was read; null otherwise. */
  defaultThreads?: number | null;
  defaultHashMb?: number | null;
  /** When it joins tournaments by itself (F21); off when never set. */
  autoJoin?: AutoJoin;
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
  maxTournaments: number | null;
  owners: string[];
}

export interface ServerView {
  id: string;
  url: string;
  name: string | null;
  tokenSet: boolean;
  connectTimeout: string;
}

/** The limits as set; null means automatic (F20). */
export interface Limits {
  announced: number | null;
  loaded: number | null;
  busy: number | null;
}

/** The machine (F20) and the limits that apply on it, automatic ones resolved. */
export interface MachineView {
  physicalCores: number | null;
  logicalCpus: number;
  memoryMb: number;
  loaded: number;
  busy: number;
}

export interface Settings {
  file: string;
  engines: EngineView[];
  limits: Limits;
  servers: ServerView[];
  ui: { port: number; address: string; loopback: boolean };
  machine: MachineView;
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
  /** Since when an admin's pause on the server holds the game (F24); the engine stays loaded. */
  heldSince?: string | null;
}

export interface Load {
  loaded: number;
  busy: number;
  maxLoaded: number;
  maxBusy: number;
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
