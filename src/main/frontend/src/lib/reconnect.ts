import type { Settings } from '@/lib/types';

/**
 * What the server learns at connect: the enabled engines with their settings, and the limits. When it differs from
 * what was true at the connect, the UI offers to reconnect.
 */
export function announcedSnapshot(settings: Settings): string {
  return JSON.stringify({
    engines: settings.engines
      .filter((engine) => engine.enabled)
      .map(({ name, command, arguments: args, workingDirectory, options, parallel }) => ({
        name,
        command,
        args,
        workingDirectory,
        options,
        parallel,
      })),
    limits: settings.limits,
  });
}
