import { Box, type SxProps, type Theme } from '@mui/material';
import { DISPLAY, tokens } from '../theme';

/*
 * The hospital look: logo, building, stethoscope, specialty icons and the heartbeat line. Drawn here, no outside
 * pictures. The cross is green on purpose: the red cross is a protected emblem.
 */

/** A medical cross made of two bands, one passing behind the other. */
export function Mark({ size = 31, dark }: { size?: number; dark?: boolean }) {
  const [front, back, gap] = dark ? ['#FFFFFF', '#9CC4B0', tokens.pine] : [tokens.pine, '#5C937C', tokens.mist];
  return (
    <svg width={size} height={size} viewBox="0 0 40 40" aria-hidden="true" style={{ flex: 'none', display: 'block' }}>
      <rect x="2" y="13.5" width="36" height="13" rx="6.5" fill={back} />
      <rect x="12" y="2" width="16" height="36" rx="8" fill={gap} />
      <rect x="13.5" y="2" width="13" height="36" rx="6.5" fill={front} />
    </svg>
  );
}

export function Logo({ size = 25, dark }: { size?: number; dark?: boolean }) {
  return (
    <Box component="span" sx={{ display: 'inline-flex', alignItems: 'center', gap: `${Math.round(size * 0.4)}px`, fontFamily: DISPLAY, fontSize: size,
      lineHeight: 1.05, letterSpacing: '-0.01em' }}>
      <Mark size={Math.round(size * 1.24)} dark={dark} /><span>CareRelay</span>
    </Box>
  );
}

const LIT = '#FFF6DC';
const GLASS = '#4E8270';
const cross = (x: number, y: number, s: number) => {
  const t = s / 3;
  return `M${x - t / 2} ${y - s / 2}h${t}v${t}h${t}v${t}h${-t}v${t}h${-t}v${-t}h${-t}v${-t}h${t}z`;
};
const range = (n: number) => Array.from({ length: n }, (_, i) => i);
const Window = ({ x, y, w, h, lit }: { x: number; y: number; w: number; h: number; lit: boolean }) =>
  <rect x={x} y={y} width={w} height={h} rx="3" fill={lit ? LIT : GLASS} />;

/** The hospital with its name over the door. A long name is squeezed to fit the sign. */
export function HospitalScene({ name = 'Hospital', sx }: { name?: string; sx?: SxProps<Theme> }) {
  return (
    <Box component="svg" viewBox="0 0 760 620" role="img" aria-label="A hospital with an ambulance outside" sx={sx}>
      <circle cx="395" cy="330" r="262" fill="#235445" />
      <rect y="572" width="760" height="48" fill="#143A2F" />
      <rect x="96" y="318" width="190" height="254" fill="#C3D8CC" />
      <rect x="88" y="308" width="198" height="12" rx="3" fill="#A5C2B3" />
      {range(4).flatMap((r) => range(4).map((c) => <Window key={`l${r}${c}`} x={110 + c * 37} y={342 + r * 52} w={25} h={32} lit={[0, 3].includes((r * 3 + c * 5) % 7)} />))}
      <rect x="482" y="262" width="184" height="310" fill="#B2CCBE" />
      <rect x="482" y="252" width="192" height="12" rx="3" fill="#95B5A4" />
      {range(5).map((r) => (
        <g key={`r${r}`}>
          <Window x={506} y={288 + r * 50} w={136} h={24} lit={r === 1} />
          <path d={`M540 ${288 + r * 50}v24M574 ${288 + r * 50}v24M608 ${288 + r * 50}v24`} stroke="#B2CCBE" strokeWidth="4" />
        </g>
      ))}
      <rect x="262" y="128" width="236" height="444" fill="#F1F6F3" />
      <rect x="252" y="116" width="256" height="14" rx="3" fill="#D3E2D9" />
      <rect x="330" y="92" width="100" height="24" fill="#D3E2D9" />
      <circle cx="380" cy="206" r="50" fill={tokens.pine} />
      <path d={cross(380, 206, 58)} fill="#fff" />
      {range(3).flatMap((r) => range(5).map((c) => <Window key={`m${r}${c}`} x={284 + c * 41} y={284 + r * 48} w={28} h={30} lit={(r * 2 + c) % 5 === 1} />))}
      <rect x="286" y="436" width="188" height="36" rx="5" fill={tokens.pine} />
      <text x="380" y="461" textAnchor="middle" fontFamily={DISPLAY} fontSize="21" fill="#fff"
        {...(name.length > 18 ? { textLength: 172, lengthAdjust: 'spacingAndGlyphs' as const } : {})}>{name}</text>
      <path d="M300 472v100M460 472v100" stroke="#A5C2B3" strokeWidth="6" />
      <rect x="326" y="488" width="108" height="84" fill={LIT} />
      <path d="M380 488v84M326 488h108M344 526v14M416 526v14" stroke={GLASS} strokeWidth="4" />
      {[[58, 500, 1], [704, 486, 1.15], [26, 528, 0.7]].map(([x, y, s]) => (
        <g key={x}><path d={`M${x} ${y}V572`} stroke="#143A2F" strokeWidth="6" /><ellipse cx={x} cy={y - 12} rx={30 * s} ry={50 * s} fill="#3D7561" /></g>
      ))}
      <g transform="translate(512 494)">
        <path d="M0 10a8 8 0 0 1 8-8h94v74H0z" fill="#fff" />
        <path d="M102 20h24a10 10 0 0 1 9 6l13 26v24h-46z" fill="#E3EDE7" />
        <path d="M110 28h14a6 6 0 0 1 5 3l8 19h-27z" fill={GLASS} />
        <rect y="54" width="148" height="7" fill={tokens.rose} />
        <path d={cross(46, 29, 30)} fill={tokens.pine} />
        <rect x="106" y="11" width="16" height="9" rx="4" fill={tokens.rose} />
        {[32, 118].map((x) => <g key={x}><circle cx={x} cy="77" r="14" fill="#0E2B23" /><circle cx={x} cy="77" r="6" fill="#C3D8CC" /></g>)}
      </g>
    </Box>
  );
}

/** Beside a patient's next visit. Decoration only. */
export function Stethoscope({ sx }: { sx?: SxProps<Theme> }) {
  return (
    <Box component="svg" viewBox="60 20 320 330" aria-hidden="true" fill="none" sx={[{ position: 'absolute', pointerEvents: 'none' }, ...(Array.isArray(sx) ? sx : [sx])]}>
      <path d="M112 52C98 130 128 184 172 194C216 184 246 130 232 52" stroke="#7FA595" strokeWidth="7" strokeLinecap="round" />
      <path d="M172 194V246C172 340 312 340 312 246V214" stroke="#C3D8CC" strokeWidth="13" strokeLinecap="round" />
      <path d="M112 52l12-14M232 52l-12-14" stroke="#fff" strokeWidth="13" strokeLinecap="round" />
      <circle cx="312" cy="172" r="42" fill="#C3D8CC" /><circle cx="312" cy="172" r="31" fill={tokens.pine} /><circle cx="312" cy="172" r="20" fill="#fff" />
    </Box>
  );
}

/** One line per specialty icon (Lucide shapes, ISC licence); a specialty without its own gets the plain cross. */
const ICONS: [RegExp, string][] = [
  [/general|family|medicine|physician/i, 'M11 2v2M5 2v2M5 3H4a2 2 0 0 0-2 2v4a6 6 0 0 0 12 0V5a2 2 0 0 0-2-2h-1M8 15a6 6 0 0 0 12 0v-3M18 10a2 2 0 1 0 4 0a2 2 0 1 0-4 0'],
  [/derma|skin/i, 'M18 11V6a2 2 0 0 0-4 0M14 10V4a2 2 0 0 0-4 0v2M10 10.5V6a2 2 0 0 0-4 0v8M18 8a2 2 0 1 1 4 0v6a8 8 0 0 1-8 8h-2c-2.8 0-4.5-.86-5.99-2.34l-3.6-3.6a2 2 0 0 1 2.83-2.82L7 15'],
  [/ortho|bone/i, 'M17 10c.7-.7 1.69 0 2.5 0a2.5 2.5 0 1 0 0-5 .5.5 0 0 1-.5-.5 2.5 2.5 0 1 0-5 0c0 .81.7 1.8 0 2.5l-7 7c-.7.7-1.69 0-2.5 0a2.5 2.5 0 0 0 0 5c.28 0 .5.22.5.5a2.5 2.5 0 1 0 5 0c0-.81-.7-1.8 0-2.5Z'],
  [/p(a|)ediatric|child/i, 'M9 12h.01M15 12h.01M10 16c.5.3 1.2.5 2 .5s1.5-.2 2-.5M19 6.3a9 9 0 0 1 1.8 3.9 2 2 0 0 1 0 3.6 9 9 0 0 1-17.6 0 2 2 0 0 1 0-3.6A9 9 0 0 1 12 3c2 0 3.5 1.1 3.5 2.5s-.9 2.5-2 2.5c-.8 0-1.5-.4-1.5-1'],
  [/cardio|heart/i, 'M19 14c1.49-1.46 3-3.21 3-5.5A5.5 5.5 0 0 0 16.5 3c-1.76 0-3 .5-4.5 2-1.5-1.5-2.74-2-4.5-2A5.5 5.5 0 0 0 2 8.5c0 2.3 1.5 4.05 3 5.5l7 7ZM3.22 12H9.5l.5-1 2 4.5 2-7 1.5 3.5h5.27'],
];
const CROSS = 'M11 2a2 2 0 0 0-2 2v5H4a2 2 0 0 0-2 2v2c0 1.1.9 2 2 2h5v5c0 1.1.9 2 2 2h2a2 2 0 0 0 2-2v-5h5a2 2 0 0 0 2-2v-2a2 2 0 0 0-2-2h-5V4a2 2 0 0 0-2-2h-2z';

export function SpecialtyIcon({ name, size = 26, bare }: { name: string | null; size?: number; bare?: boolean }) {
  const icon = (
    <svg width={size} height={size} viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.3" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true" style={{ flex: 'none' }}>
      <path d={ICONS.find(([test]) => name && test.test(name))?.[1] ?? CROSS} />
    </svg>
  );
  return bare ? icon : (
    <Box component="span" sx={{ width: 52, height: 52, borderRadius: '16px', bgcolor: tokens.celadon2, color: tokens.pine, display: 'flex', alignItems: 'center',
      justifyContent: 'center', flex: 'none' }}>{icon}</Box>
  );
}

const PULSE = 'M0 40H70l10-12 10 12h16l8 8 14-46 14 64 10-26h18l10-14 12 14H320';

/** A heartbeat line of which `part` (0 to 1) is still lit. */
export function Heartbeat({ part, dark }: { part: number; dark?: boolean }) {
  return (
    <svg viewBox="0 0 320 72" aria-hidden="true" fill="none" style={{ width: '100%', display: 'block' }}>
      <path d={PULSE} stroke={dark ? '#5E8375' : tokens.edge} strokeWidth="2" />
      <path d={PULSE} pathLength="100" stroke={dark ? '#fff' : tokens.rose} strokeWidth="3" strokeDasharray={`${Math.max(0, Math.min(1, part)) * 100} 100`} />
    </svg>
  );
}

/** A sheet of paper, for a report. */
export function FileIcon() {
  return (
    <svg width="16" height="18" viewBox="0 0 16 18" fill="none" stroke="currentColor" strokeWidth="1.3" strokeLinejoin="round" aria-hidden="true" style={{ flex: 'none' }}>
      <path d="M2 1h8l4 4v12H2zM10 1v4h4M5 9h6M5 12.5h6" />
    </svg>
  );
}
