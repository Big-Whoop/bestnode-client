import { memoryText } from '@/lib/footprint';
import type { CatalogueView, InstallView, MachineView } from '@/lib/types';

/** The server as the wizard saves it: its id is the host, its URL the client endpoint (F25). */
export interface ServerAddress {
  id: string;
  url: string;
  host: string;
}

/**
 * The client endpoint of a server's site: `https://host` becomes `wss://host/ws/client`, `http://` becomes `ws://`.
 * A `ws://` or `wss://` address is taken as it is. Throws with a message for anything else.
 */
export function serverAddress(site: string): ServerAddress {
  const text = site.trim();
  let url: URL;
  try {
    url = new URL(/^[a-z][a-z0-9+.-]*:\/\//i.test(text) ? text : `https://${text}`);
  } catch {
    throw new Error('Enter the address of the server, e.g. https://bestnode.example.org');
  }
  const scheme = { 'https:': 'wss:', 'http:': 'ws:', 'wss:': 'wss:', 'ws:': 'ws:' }[url.protocol];
  if (scheme === undefined || url.hostname === '') {
    throw new Error('The address must start with https:// (or http:// in a home network)');
  }
  const path = url.protocol.startsWith('ws') && url.pathname.endsWith('/ws/client') ? url.pathname : '/ws/client';
  return { id: url.host, url: `${scheme}//${url.host}${path}`, host: url.host };
}

/**
 * What the Servers page saves for an address: a `ws://` or `wss://` URL with a path as it is (a server behind a
 * prefix), anything else, the site alone included, as the client endpoint of that site.
 */
export function serverEndpoint(text: string): string {
  const trimmed = text.trim();
  if (/^[a-z][a-z0-9+.-]*:(?!\/\/)/i.test(trimmed) && !/^[^/]+:\d+(\/|$)/.test(trimmed)) {
    throw new Error('Enter the address of the server, e.g. https://bestnode.example.org');
  }
  const path = /^wss?:\/\/[^/]+(\/.*)?$/i.exec(trimmed)?.[1];
  return path !== undefined && path !== '/' ? trimmed : serverAddress(trimmed).url;
}

/** The server's site for a client endpoint: the other way round, for the approval page's host. */
export function siteOf(endpoint: string): string {
  return endpoint.replace(/^ws(s?):\/\//, 'http$1://').replace(/\/ws\/client$/, '');
}

/** Where a job stands, as one line. */
export function installText(job: InstallView): string {
  switch (job.state) {
    case 'queued':
      return 'waiting';
    case 'downloading':
      return job.total > 0 ? `Downloading ${megabytes(job.bytes)} of ${megabytes(job.total)}` : 'Downloading…';
    case 'unpacking':
      return 'Checked; unpacking…';
    case 'testing':
      return 'Testing on this computer…';
    case 'done':
      return 'ready';
    case 'failed':
      return job.failure ?? 'failed';
  }
}

/** The share of a download that has arrived, 0 to 1, or null when it is not downloading. */
export function downloaded(job: InstallView): number | null {
  return job.state === 'downloading' && job.total > 0 ? Math.min(1, job.bytes / job.total) : null;
}

/** Bytes as people say a download's size: 48 MB. */
export function megabytes(bytes: number): string {
  return `${Math.max(1, Math.round(bytes / (1024 * 1024)))} MB`;
}

/** Whether a job still runs or waits. */
export function busy(job: InstallView | null): boolean {
  return job !== null && job.state !== 'done' && job.state !== 'failed';
}

/** The catalogue engines this machine can run: those with a build for it. */
export function offered(catalogue: CatalogueView[]): CatalogueView[] {
  return catalogue.filter((engine) => engine.build !== null);
}

/** The processor features the wizard shows, in the order of their generations, with whether this machine has them. */
export function featureList(machine: MachineView): { name: string; has: boolean }[] {
  const features = machine.features ?? [];
  if (machine.arch === 'arm64') {
    return [{ name: 'DotProd', has: features.includes('arm64-dotprod') }];
  }
  return [
    { name: 'SSE4.2', has: features.includes('x86-64-v2') },
    { name: 'AVX2', has: features.includes('x86-64-v3') },
    { name: 'AVX-512', has: features.includes('x86-64-v4') },
    { name: 'VNNI', has: features.includes('avx512-vnni') || features.includes('avx-vnni') },
    { name: 'VBMI2', has: features.includes('avx512-vbmi2') },
  ];
}

/** "Linux, x86-64". */
export function systemText(machine: MachineView): string {
  const os = { linux: 'Linux', windows: 'Windows', macos: 'macOS', other: 'another system' }[machine.os ?? 'other'];
  return `${os}, ${machine.arch ?? 'other'}`;
}

/** One choice's numbers: "4 threads, 8 GB" or "16 threads, 75 % of the memory". */
export function shareText(limits: { threads: number; memoryGb: number | null }, machine: MachineView): string {
  const memory = limits.memoryGb === null ? memoryText(Math.floor(machine.memoryMb * 0.75)) : memoryText(Math.round(limits.memoryGb * 1024));
  return `${limits.threads} ${limits.threads === 1 ? 'thread' : 'threads'}, ${memory}`;
}
