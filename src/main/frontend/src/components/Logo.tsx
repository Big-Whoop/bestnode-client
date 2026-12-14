// BestNode's mascot, the same drawing as in the server's web UI: a computer holding up White and Black. The colours
// are the --logo-* tokens in index.css; public/favicon.svg and branding/ (copies of the server's) hold the same
// drawing with those tokens' palette values.
export function Logo({ className }: { className?: string }) {
  const limb = { fill: 'none', stroke: 'var(--logo-limb)', strokeWidth: 5, strokeLinecap: 'round', strokeLinejoin: 'round' } as const;
  return (
    <svg viewBox="8 0 112 112" className={className} aria-hidden="true">
      <g transform="translate(0 6)">
        <path d="M54 76L51 98L43 100" {...limb} />
        <path d="M74 76L77 98L85 100" {...limb} />
        <path d="M41 52L29 44L24 30" {...limb} />
        <path d="M87 52L99 44L104 30" {...limb} />
        <g
          transform="translate(24 30) scale(1.3) translate(-24 -30)"
          fill="var(--logo-white-piece)"
          stroke="var(--logo-white-outline)"
          strokeWidth={2}
          strokeLinejoin="round"
        >
          <path d="M18 25C19 21 21 19 21 16H27C27 19 29 21 30 25Z" />
          <rect x={15} y={25} width={18} height={5} rx={2} />
          <rect x={18} y={14} width={12} height={3} rx={1.5} />
          <circle cx={24} cy={9} r={5} />
        </g>
        <g transform="translate(87.2 -2.48) scale(0.56)">
          <polygon
            points="12,58 48,58 48,52 44,49 46,32 42,18 36,6 32,12 25,14 9,30 10,38 16,40 26,34 23,44 16,50 12,52"
            fill="var(--logo-black-piece)"
            stroke="var(--logo-black-outline)"
            strokeWidth={3.57}
            strokeLinejoin="round"
          />
          <circle cx={29} cy={21} r={2.6} fill="var(--logo-black-outline)" />
        </g>
        <rect x={40} y={34} width={48} height={42} rx={9} fill="var(--logo-body)" />
        <rect x={46} y={40} width={36} height={27} rx={4} fill="var(--logo-screen)" />
        <rect x={54} y={48.6} width={6} height={8} rx={3} fill="var(--logo-face)" />
        <rect x={68} y={48.6} width={6} height={8} rx={3} fill="var(--logo-face)" />
        <path d="M57 61.6Q64 66.6 71 61.6" fill="none" stroke="var(--logo-face)" strokeWidth={2.6} strokeLinecap="round" />
        <rect x={52} y={70} width={10} height={2.5} rx={1.2} fill="var(--logo-body-accent)" />
        <circle cx={76} cy={71.2} r={1.8} fill="var(--logo-face)" />
        <circle cx={24} cy={31} r={3.5} fill="var(--logo-limb)" />
        <circle cx={104} cy={31} r={3.5} fill="var(--logo-limb)" />
      </g>
    </svg>
  );
}
