import React from 'react';
import {
  AbsoluteFill,
  Audio,
  Easing,
  Img,
  OffthreadVideo,
  Sequence,
  interpolate,
  spring,
  staticFile,
  useCurrentFrame,
  useVideoConfig,
} from 'remotion';
import storyboardRaw from './storyboard.json';
import captionsRaw from '../public/captions.json';
import manifestRaw from '../public/assets_manifest.json';

export interface CaptionWord {
  word: string;
  startSec: number;
  endSec: number;
}

interface SeriesPoint {
  label: string;
  value: number;
}

interface VisualSpec {
  metric?: string;
  metric_label?: string;
  progress_pct?: number;
  unit?: string;
  series?: SeriesPoint[];
  diagram_label?: string;
  nodes?: string[];
  items?: string[];
  left_title?: string;
  left_points?: string[];
  right_title?: string;
  right_points?: string[];
}

interface StoryScene {
  id: string;
  start_sec: number;
  duration_sec: number;
  headline: string;
  subtext?: string;
  layout_mode?: string;
  graphic_archetype?: string;
  visual_type?: string;
  visual_spec?: VisualSpec;
  broll_focus?: string;
  camera_motion?: string;
  transition_in?: string;
  sfx_cue?: string;
  broll_file?: string;
}

interface VisualTheme {
  surface_mode?: string;
  primary_hex?: string;
  accent_hex?: string;
  bg_hex?: string;
  text_hex?: string;
  muted_hex?: string;
  typography_style?: string;
}

interface StoryboardData {
  title: string;
  mood?: string;
  has_voiceover?: boolean;
  has_bgm?: boolean;
  has_brand_logo?: boolean;
  creative_direction?: {
    genre?: string;
    tone?: string;
    visual_theme?: VisualTheme;
  };
  scenes: StoryScene[];
}

interface ManifestEntry {
  sceneId: string;
  clipPath: string;
  sfxPath?: string;
  source?: string;
  brollFocus?: string;
  mediaType?: string;
}

const DEFAULT_PRIMARY = '#FF6B4A';
const DEFAULT_ACCENT = '#38BDF8';
const DEFAULT_BG = '#090B12';
const WATERMARK = 'FORGE STUDIO';

const isImageAsset = (clipPath: string): boolean => /\.(jpe?g|png|webp|avif)$/i.test(clipPath);

const pickFontStack = (typographyStyle?: string): string => {
  switch (typographyStyle) {
    case 'editorial_serif':
      return "'Georgia', 'Liberation Serif', serif";
    case 'condensed_bold':
      return "'Arial Narrow', 'Impact', 'Liberation Sans', sans-serif";
    case 'tech_mono':
      return "'Inter', 'Liberation Sans', sans-serif";
    default:
      return "'Inter', 'Liberation Sans', system-ui, -apple-system, sans-serif";
  }
};

export const KineticCaptions: React.FC<{ captions: CaptionWord[] }> = ({ captions }) => {
  const frame = useCurrentFrame();
  const { fps, height } = useVideoConfig();
  if (!captions || captions.length === 0) return null;

  const currentSec = frame / fps;
  let activeIdx = captions.findIndex((w: CaptionWord) => currentSec >= w.startSec && currentSec <= w.endSec);
  if (activeIdx < 0) {
    for (let i = captions.length - 1; i >= 0; i--) {
      if (captions[i].startSec <= currentSec) {
        activeIdx = i;
        break;
      }
    }
  }
  if (activeIdx < 0) {
    activeIdx = 0;
  }

  const chunkSize = 3;
  const chunkStart = Math.floor(activeIdx / chunkSize) * chunkSize;
  const chunkWords = captions.slice(chunkStart, chunkStart + chunkSize);
  const bottomOffset = height >= 1400 ? 220 : 88;
  const isPortrait = height >= 1200;

  return (
    <div
      style={{
        position: 'absolute',
        bottom: bottomOffset,
        left: 0,
        right: 0,
        display: 'flex',
        justifyContent: 'center',
        pointerEvents: 'none',
        zIndex: 40,
      }}
    >
      <div
        style={{
          maxWidth: '88%',
          display: 'flex',
          flexWrap: 'wrap',
          justifyContent: 'center',
          alignItems: 'center',
          gap: '8px 12px',
          padding: '12px 22px',
          borderRadius: 20,
          backgroundColor: 'rgba(8, 10, 16, 0.72)',
          border: '1px solid rgba(255, 255, 255, 0.16)',
          boxShadow: '0 14px 36px rgba(0, 0, 0, 0.65)',
        }}
      >
        {chunkWords.map((w: CaptionWord, idx: number) => {
          const globalIdx = chunkStart + idx;
          const isCurrent = globalIdx === activeIdx;
          return (
            <span
              key={`${w.startSec}-${globalIdx}`}
              style={{
                display: 'inline-block',
                fontFamily: "'Arial Narrow', 'Impact', 'Inter', sans-serif",
                fontWeight: 900,
                fontSize: isPortrait ? (isCurrent ? 44 : 40) : (isCurrent ? 36 : 33),
                lineHeight: 1.12,
                letterSpacing: 0.4,
                textTransform: 'uppercase',
                color: '#FFFFFF',
                backgroundColor: isCurrent ? '#FF5500' : 'transparent',
                padding: isCurrent ? '6px 16px' : '6px 4px',
                borderRadius: 12,
                transform: isCurrent ? 'scale(1.06)' : 'scale(1)',
                boxShadow: isCurrent ? '0 6px 20px rgba(255, 85, 0, 0.55)' : 'none',
                textShadow: '0 3px 12px rgba(0, 0, 0, 0.96), 0 1px 4px rgba(0, 0, 0, 0.98)',
                wordBreak: 'break-word',
              }}
            >
              {w.word}
            </span>
          );
        })}
      </div>
    </div>
  );
};

const AnimatedChartGraphic: React.FC<{
  spec?: VisualSpec;
  primary: string;
  accent: string;
  isBar: boolean;
  index: number;
}> = ({ spec, primary, accent, isBar, index }) => {
  const frame = useCurrentFrame();
  const { fps, durationInFrames } = useVideoConfig();
  const safeDur = Math.max(20, durationInFrames);
  const drawProg = interpolate(frame, [0, Math.max(12, Math.min(44, safeDur - 4))], [0, 1], {
    easing: Easing.bezier(0.22, 1, 0.36, 1),
    extrapolateLeft: 'clamp',
    extrapolateRight: 'clamp',
  });
  const pulse = 0.92 + 0.08 * Math.sin(frame * 0.14);

  const series: SeriesPoint[] =
    spec?.series && spec.series.length >= 2
      ? spec.series.slice(0, 6)
      : [
          { label: 'P1', value: 28 },
          { label: 'P2', value: 52 },
          { label: 'P3', value: 78 },
          { label: 'P4', value: 118 },
        ];
  const maxVal = Math.max(1, ...series.map((s: SeriesPoint) => Number(s.value) || 1));
  const chartW = 680;
  const chartH = 190;
  const padX = 48;
  const padY = 26;

  const points = series.map((pt: SeriesPoint, i: number) => {
    const x = padX + (i * (chartW - padX * 2)) / Math.max(1, series.length - 1);
    const y = chartH - padY - ((Number(pt.value) || 0) / maxVal) * (chartH - padY * 2 - 12);
    return { x, y, label: pt.label, value: pt.value };
  });

  const linePath = points.map((p, i) => `${i === 0 ? 'M' : 'L'} ${p.x.toFixed(1)} ${p.y.toFixed(1)}`).join(' ');
  const areaPath = `${linePath} L ${points[points.length - 1].x.toFixed(1)} ${chartH - padY} L ${points[0].x.toFixed(1)} ${chartH - padY} Z`;
  const gradId = `chartArea-${index}`;

  return (
    <div
      style={{
        width: '100%',
        maxWidth: 800,
        marginTop: 22,
        padding: '20px 24px',
        borderRadius: 24,
        backgroundColor: 'rgba(11, 15, 26, 0.78)',
        border: `1px solid ${accent}55`,
        boxShadow: `0 20px 44px rgba(0, 0, 0, 0.45)`,
      }}
    >
      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'baseline', marginBottom: 10 }}>
        <span style={{ color: accent, fontSize: 18, fontWeight: 800, letterSpacing: 2 }}>
          {spec?.metric_label || spec?.diagram_label || 'LIVE TRAJECTORY'}
        </span>
        <span style={{ color: '#F8FAFC', fontSize: 32, fontWeight: 900, transform: `scale(${pulse})` }}>
          {spec?.metric || `${series[series.length - 1].value}${spec?.unit || '%'}`}
        </span>
      </div>
      <svg width="680" height="190" viewBox="0 0 680 190" style={{ width: '100%', height: 'auto' }}>
        <defs>
          <linearGradient id={gradId} x1="0%" y1="0%" x2="0%" y2="100%">
            <stop offset="0%" stopColor={primary} stopOpacity="0.48" />
            <stop offset="100%" stopColor={accent} stopOpacity="0.02" />
          </linearGradient>
        </defs>
        {[0.25, 0.5, 0.75].map((r: number, i: number) => (
          <line
            key={i}
            x1={padX}
            y1={padY + r * (chartH - padY * 2)}
            x2={chartW - padX}
            y2={padY + r * (chartH - padY * 2)}
            stroke="rgba(255,255,255,0.10)"
            strokeDasharray="6 6"
          />
        ))}
        {isBar ? (
          points.map((p, i: number) => {
            const barSpr = spring({ frame: Math.max(0, frame - i * 4), fps, config: { damping: 14, stiffness: 120 } });
            const targetH = Math.max(12, chartH - padY - p.y);
            const h = targetH * barSpr;
            return (
              <g key={i}>
                <rect
                  x={p.x - 24}
                  y={chartH - padY - h}
                  width="48"
                  height={h}
                  rx="10"
                  fill={i % 2 === 0 ? primary : accent}
                />
                <text x={p.x} y={chartH - 4} fill="#CBD5E1" fontSize="15" fontWeight="700" textAnchor="middle">
                  {p.label.slice(0, 8)}
                </text>
              </g>
            );
          })
        ) : (
          <>
            <path d={areaPath} fill={`url(#${gradId})`} opacity={drawProg} />
            <path
              d={linePath}
              fill="none"
              stroke={primary}
              strokeWidth="5"
              strokeLinecap="round"
              strokeLinejoin="round"
              strokeDasharray="1200"
              strokeDashoffset={1200 * (1 - drawProg)}
            />
            {points.map((p, i: number) => {
              const show = spring({ frame: Math.max(0, frame - i * 5), fps, config: { damping: 14, stiffness: 130 } });
              return (
                <g key={i} opacity={show}>
                  <circle cx={p.x} cy={p.y} r="8" fill={accent} stroke="#FFFFFF" strokeWidth="2.5" />
                  <text x={p.x} y={chartH - 4} fill="#CBD5E1" fontSize="15" fontWeight="700" textAnchor="middle">
                    {p.label.slice(0, 8)}
                  </text>
                </g>
              );
            })}
          </>
        )}
      </svg>
    </div>
  );
};

const AnimatedSvgDiagram: React.FC<{ spec?: VisualSpec; primary: string; accent: string; index: number }> = ({
  spec,
  primary,
  accent,
  index,
}) => {
  const frame = useCurrentFrame();
  const { fps } = useVideoConfig();
  const nodes = spec?.nodes && spec.nodes.length >= 2 ? spec.nodes.slice(0, 4) : ['HOOK', 'CRAFT', 'SYNC', 'DELIVER'];
  const sweep = interpolate(frame, [0, 42], [0, 1], { extrapolateLeft: 'clamp', extrapolateRight: 'clamp' });
  const orbitDeg = (frame * 1.6) % 360;
  const gradId = `forgePipeGrad-${index}`;

  return (
    <div
      style={{
        width: '100%',
        maxWidth: 820,
        marginTop: 22,
        padding: '16px 20px',
        borderRadius: 24,
        backgroundColor: 'rgba(11, 15, 26, 0.72)',
        border: `1px solid ${accent}44`,
      }}
    >
      <svg width="760" height="220" viewBox="0 0 760 220" style={{ width: '100%', height: 'auto' }}>
        <defs>
          <linearGradient id={gradId} x1="0%" y1="0%" x2="100%" y2="0%">
            <stop offset="0%" stopColor={primary} />
            <stop offset="100%" stopColor={accent} />
          </linearGradient>
        </defs>
        <line
          x1="85"
          y1="110"
          x2={85 + 590 * sweep}
          y2="110"
          stroke={`url(#${gradId})`}
          strokeWidth="6"
          strokeLinecap="round"
        />
        {nodes.map((label: string, i: number) => {
          const cx = 85 + (i * 590) / Math.max(1, nodes.length - 1);
          const nodeSpring = spring({ frame: Math.max(0, frame - i * 5), fps, config: { damping: 14, stiffness: 130 } });
          const r = 42 * (0.45 + 0.55 * nodeSpring);
          const strokeDash = 2 * Math.PI * 52;
          return (
            <g key={`${label}-${i}`} opacity={nodeSpring}>
              <circle
                cx={cx}
                cy="110"
                r="52"
                fill="none"
                stroke={i % 2 === 0 ? primary : accent}
                strokeWidth="2.5"
                strokeDasharray={`${strokeDash * 0.65} ${strokeDash}`}
                transform={`rotate(${orbitDeg + i * 45} ${cx} 110)`}
                opacity="0.75"
              />
              <circle cx={cx} cy="110" r={r} fill="rgba(15, 23, 42, 0.92)" stroke={accent} strokeWidth="3" />
              <text
                x={cx}
                y="116"
                fill="#F8FAFC"
                fontSize="15"
                fontWeight="800"
                textAnchor="middle"
                fontFamily="Inter, system-ui, sans-serif"
              >
                {label.slice(0, 10).toUpperCase()}
              </text>
            </g>
          );
        })}
      </svg>
    </div>
  );
};

const SplitComparisonGraphic: React.FC<{ spec?: VisualSpec; accent: string; isPortrait: boolean }> = ({
  spec,
  accent,
  isPortrait,
}) => {
  const frame = useCurrentFrame();
  const { fps } = useVideoConfig();
  const leftSpring = spring({ frame, fps, config: { damping: 15, stiffness: 120 } });
  const rightSpring = spring({ frame: Math.max(0, frame - 6), fps, config: { damping: 14, stiffness: 130 } });
  const leftTitle = spec?.left_title || 'BEFORE';
  const rightTitle = spec?.right_title || 'AFTER';
  const leftPts = spec?.left_points && spec.left_points.length > 0 ? spec.left_points.slice(0, 3) : ['Slow process', 'High friction'];
  const rightPts = spec?.right_points && spec.right_points.length > 0 ? spec.right_points.slice(0, 3) : ['Automated flow', 'Precision results'];

  return (
    <div
      style={{
        width: '100%',
        maxWidth: 840,
        display: 'flex',
        flexDirection: isPortrait ? 'column' : 'row',
        gap: 16,
        marginTop: 22,
        justifyContent: 'center',
      }}
    >
      <div
        style={{
          flex: 1,
          padding: '18px 20px',
          borderRadius: 20,
          backgroundColor: 'rgba(15, 23, 42, 0.80)',
          border: '1px solid rgba(255,255,255,0.16)',
          opacity: leftSpring,
          transform: `translateX(${(1 - leftSpring) * -28}px)`,
          textAlign: 'left',
        }}
      >
        <div style={{ color: '#94A3B8', fontSize: 18, fontWeight: 800, letterSpacing: 2, marginBottom: 8 }}>{leftTitle}</div>
        {leftPts.map((pt: string, idx: number) => (
          <div key={idx} style={{ color: '#E2E8F0', fontSize: 24, fontWeight: 600, marginBottom: 6, wordBreak: 'break-word' }}>
            ✕ {pt}
          </div>
        ))}
      </div>
      <div
        style={{
          flex: 1,
          padding: '18px 20px',
          borderRadius: 20,
          backgroundColor: 'rgba(15, 23, 42, 0.88)',
          border: `2px solid ${accent}`,
          boxShadow: `0 12px 32px ${accent}33`,
          opacity: rightSpring,
          transform: `translateX(${(1 - rightSpring) * 28}px)`,
          textAlign: 'left',
        }}
      >
        <div style={{ color: accent, fontSize: 18, fontWeight: 800, letterSpacing: 2, marginBottom: 8 }}>{rightTitle}</div>
        {rightPts.map((pt: string, idx: number) => (
          <div key={idx} style={{ color: '#FFFFFF', fontSize: 24, fontWeight: 700, marginBottom: 6, wordBreak: 'break-word' }}>
            ✓ {pt}
          </div>
        ))}
      </div>
    </div>
  );
};

const BrollHudGraphic: React.FC<{ spec?: VisualSpec; primary: string; accent: string }> = ({ spec, primary, accent }) => {
  const frame = useCurrentFrame();
  const { fps } = useVideoConfig();
  const bars = [0.45, 0.82, 0.65, 0.94, 0.58, 0.88, 0.72, 0.96, 0.62, 0.78];
  const cardSpring = spring({ frame: Math.max(0, frame - 4), fps, config: { damping: 14, stiffness: 125 } });
  const metric = spec?.metric || '100%';
  const label = spec?.metric_label || 'LIVE TELEMETRY';

  return (
    <div
      style={{
        width: '100%',
        maxWidth: 780,
        marginTop: 22,
        padding: '20px 24px',
        borderRadius: 22,
        backgroundColor: 'rgba(9, 11, 18, 0.78)',
        border: `1px solid ${accent}66`,
        opacity: cardSpring,
        transform: `translateY(${(1 - cardSpring) * 20}px)`,
      }}
    >
      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 12 }}>
        <span style={{ color: accent, fontSize: 18, fontWeight: 800, letterSpacing: 2 }}>{label}</span>
        <span style={{ color: '#F8FAFC', fontSize: 30, fontWeight: 900 }}>{metric}</span>
      </div>
      <svg width="700" height="76" viewBox="0 0 700 76" style={{ width: '100%', height: 'auto' }}>
        {bars.map((baseH: number, idx: number) => {
          const wave = 0.5 + 0.5 * Math.sin(frame * 0.22 + idx * 0.75);
          const h = Math.max(12, Math.round(68 * baseH * (0.45 + 0.55 * wave)));
          return (
            <rect
              key={idx}
              x={idx * 70 + 8}
              y={72 - h}
              width="48"
              height={h}
              rx="8"
              fill={idx % 2 === 0 ? primary : accent}
              opacity="0.92"
            />
          );
        })}
      </svg>
    </div>
  );
};

const TakeawayListGraphic: React.FC<{ spec?: VisualSpec; primary: string; accent: string }> = ({
  spec,
  primary,
  accent,
}) => {
  const frame = useCurrentFrame();
  const { fps } = useVideoConfig();
  const items =
    spec?.items && spec.items.length > 0
      ? spec.items.slice(0, 3)
      : ['Clear narrative structure', 'Continuous kinetic depth', 'Synchronized audio & captions'];

  return (
    <div style={{ width: '100%', maxWidth: 800, marginTop: 22, display: 'flex', flexDirection: 'column', gap: 12 }}>
      {items.map((item: string, idx: number) => {
        const s = spring({ frame: Math.max(0, frame - idx * 6), fps, config: { damping: 14, stiffness: 130 } });
        return (
          <div
            key={idx}
            style={{
              display: 'flex',
              alignItems: 'center',
              gap: 14,
              padding: '14px 20px',
              borderRadius: 18,
              backgroundColor: 'rgba(15, 23, 42, 0.82)',
              border: `1px solid ${accent}55`,
              opacity: s,
              transform: `translateY(${(1 - s) * 22}px)`,
              textAlign: 'left',
            }}
          >
            <div
              style={{
                width: 32,
                height: 32,
                borderRadius: 999,
                backgroundColor: idx % 2 === 0 ? primary : accent,
                color: '#090B12',
                fontSize: 18,
                fontWeight: 900,
                display: 'flex',
                alignItems: 'center',
                justifyContent: 'center',
                flexShrink: 0,
              }}
            >
              {idx + 1}
            </div>
            <span style={{ color: '#F8FAFC', fontSize: 25, fontWeight: 700, wordBreak: 'break-word', overflowWrap: 'anywhere' }}>
              {item}
            </span>
          </div>
        );
      })}
    </div>
  );
};

const RadialMetricBadge: React.FC<{ spec?: VisualSpec; accent: string }> = ({ spec, accent }) => {
  const frame = useCurrentFrame();
  const { fps } = useVideoConfig();
  const pop = spring({ frame: Math.max(0, frame - 4), fps, config: { damping: 13, stiffness: 140 } });
  const sweepDeg = interpolate(frame, [0, 60], [0, 360], { extrapolateRight: 'extend' });
  const pct = Math.min(100, Math.max(15, Number(spec?.progress_pct || 84)));
  const circ = 2 * Math.PI * 36;
  const arcLen = circ * (pct / 100) * pop;
  const metric = spec?.metric || `${pct}%`;
  const label = spec?.metric_label || 'KEY INSIGHT';

  return (
    <div
      style={{
        marginTop: 22,
        display: 'flex',
        alignItems: 'center',
        gap: 20,
        padding: '16px 26px',
        borderRadius: 22,
        backgroundColor: 'rgba(9, 11, 18, 0.80)',
        border: `1px solid ${accent}66`,
        opacity: pop,
        transform: `scale(${0.92 + 0.08 * pop})`,
      }}
    >
      <svg width="86" height="86" viewBox="0 0 86 86">
        <circle cx="43" cy="43" r="36" fill="none" stroke="rgba(255,255,255,0.16)" strokeWidth="6" />
        <circle
          cx="43"
          cy="43"
          r="36"
          fill="none"
          stroke={accent}
          strokeWidth="6"
          strokeDasharray={`${arcLen} ${circ}`}
          strokeLinecap="round"
          transform={`rotate(${sweepDeg * 0.45 - 90} 43 43)`}
        />
        <line
          x1="43"
          y1="43"
          x2="43"
          y2="20"
          stroke="#F8FAFC"
          strokeWidth="3.5"
          strokeLinecap="round"
          transform={`rotate(${sweepDeg * 0.6} 43 43)`}
        />
      </svg>
      <div style={{ textAlign: 'left' }}>
        <div style={{ color: accent, fontSize: 38, fontWeight: 900, lineHeight: 1 }}>{metric}</div>
        <div style={{ color: '#E2E8F0', fontSize: 17, fontWeight: 700, letterSpacing: 2, marginTop: 4 }}>{label}</div>
      </div>
    </div>
  );
};

const SceneView: React.FC<{
  scene: StoryScene;
  clipPath: string;
  primary: string;
  accent: string;
  index: number;
  isPortrait: boolean;
}> = ({ scene, clipPath, primary, accent, index, isPortrait }) => {
  const frame = useCurrentFrame();
  const { fps, durationInFrames } = useVideoConfig();
  const safeDur = Math.max(20, durationInFrames);

  const enterSpr = spring({ frame, fps, config: { damping: 14, stiffness: 125, mass: 0.9 } });
  const enterAlpha = index === 0 ? 1 : interpolate(frame, [0, 8], [0, 1], { extrapolateLeft: 'clamp', extrapolateRight: 'clamp' });
  const slideY = index === 0 ? 0 : (1 - enterSpr) * 32;

  const motion = scene.camera_motion || 'ken-burns-in';
  const kenBurnsScale =
    motion === 'ken-burns-out'
      ? interpolate(frame, [0, safeDur], [1.16, 1.0], { extrapolateLeft: 'clamp', extrapolateRight: 'clamp' })
      : interpolate(frame, [0, safeDur], [1.0, 1.16], { extrapolateLeft: 'clamp', extrapolateRight: 'clamp' });
  const panX = interpolate(
    frame,
    [0, safeDur],
    index % 2 === 0 ? [-20, 20] : [20, -20],
    { extrapolateLeft: 'clamp', extrapolateRight: 'clamp' }
  );
  const panY = interpolate(
    frame,
    [0, safeDur],
    motion === 'parallax-up' ? [22, -22] : [-10, 10],
    { extrapolateLeft: 'clamp', extrapolateRight: 'clamp' }
  );

  const accentColor = index % 2 === 0 ? primary : accent;
  const archetype = (scene.graphic_archetype || scene.visual_type || 'metric_counter').toLowerCase();
  const badgeText = `0${index + 1} · ${(scene.layout_mode || scene.visual_type || 'scene').split('_').join(' ').toUpperCase()}`;

  return (
    <AbsoluteFill style={{ opacity: enterAlpha, overflow: 'hidden' }}>
      {clipPath ? (
        <AbsoluteFill
          style={{
            transform: `scale(${kenBurnsScale}) translate(${panX}px, ${panY}px)`,
            opacity: isImageAsset(clipPath) ? 0.92 : 0.85,
          }}
        >
          {isImageAsset(clipPath) ? (
            <Img src={staticFile(clipPath)} style={{ width: '100%', height: '100%', objectFit: 'cover' }} />
          ) : (
            <OffthreadVideo src={staticFile(clipPath)} muted style={{ width: '100%', height: '100%', objectFit: 'cover' }} />
          )}
        </AbsoluteFill>
      ) : null}

      <AbsoluteFill
        style={{
          background:
            'linear-gradient(180deg, rgba(8,10,16,0.72) 0%, rgba(8,10,16,0.34) 44%, rgba(8,10,16,0.88) 100%)',
          pointerEvents: 'none',
        }}
      />

      <AbsoluteFill
        style={{
          justifyContent: 'center',
          alignItems: 'center',
          paddingLeft: 52,
          paddingRight: 52,
          paddingTop: isPortrait ? 136 : 64,
          paddingBottom: isPortrait ? 330 : 175,
        }}
      >
        <div
          style={{
            width: '100%',
            maxWidth: '92%',
            display: 'flex',
            flexDirection: 'column',
            alignItems: 'center',
            textAlign: 'center',
            transform: `translateY(${slideY}px) scale(${0.95 + enterSpr * 0.05})`,
          }}
        >
          <div
            style={{
              display: 'inline-block',
              padding: '7px 20px',
              borderRadius: 999,
              border: `2px solid ${accentColor}`,
              color: accentColor,
              fontSize: 19,
              fontWeight: 800,
              letterSpacing: 3,
              marginBottom: 16,
              backgroundColor: 'rgba(9, 11, 18, 0.78)',
            }}
          >
            {badgeText}
          </div>

          <h1
            style={{
              color: '#F8FAFC',
              fontSize: isPortrait ? 68 : 60,
              fontWeight: 900,
              lineHeight: 1.06,
              margin: 0,
              maxWidth: '92%',
              wordBreak: 'break-word',
              overflowWrap: 'anywhere',
              textShadow: '0 10px 32px rgba(0, 0, 0, 0.80)',
            }}
          >
            {scene.headline}
          </h1>

          {scene.subtext ? (
            <p
              style={{
                color: '#E2E8F0',
                fontSize: isPortrait ? 29 : 25,
                fontWeight: 500,
                lineHeight: 1.28,
                marginTop: 12,
                marginBottom: 0,
                maxWidth: '86%',
                wordBreak: 'break-word',
                overflowWrap: 'anywhere',
                textShadow: '0 4px 16px rgba(0, 0, 0, 0.85)',
              }}
            >
              {scene.subtext}
            </p>
          ) : null}

          {(archetype === 'line_chart' || archetype === 'bar_chart') && (
            <AnimatedChartGraphic spec={scene.visual_spec} primary={primary} accent={accentColor} isBar={archetype === 'bar_chart'} index={index} />
          )}
          {(archetype === 'process_nodes' || archetype === 'route_map' || archetype === 'svg_diagram') && (
            <AnimatedSvgDiagram spec={scene.visual_spec} primary={primary} accent={accentColor} index={index} />
          )}
          {(archetype === 'split_cards' || archetype === 'split_comparison') && (
            <SplitComparisonGraphic spec={scene.visual_spec} accent={accentColor} isPortrait={isPortrait} />
          )}
          {(archetype === 'waveform_pulse' || archetype === 'broll_hud') && (
            <BrollHudGraphic spec={scene.visual_spec} primary={primary} accent={accentColor} />
          )}
          {(archetype === 'checklist_cards' || archetype === 'feature_callouts' || archetype === 'timeline_milestones' || archetype === 'takeaway_list') && (
            <TakeawayListGraphic spec={scene.visual_spec} primary={primary} accent={accentColor} />
          )}
          {(archetype === 'metric_counter' || archetype === 'radial_gauge' || archetype === 'kinetic_hook' || archetype === 'typography_kinetic') && (
            <RadialMetricBadge spec={scene.visual_spec} accent={accentColor} />
          )}
        </div>
      </AbsoluteFill>
    </AbsoluteFill>
  );
};

export const MainVideo: React.FC = () => {
  const frame = useCurrentFrame();
  const { fps, durationInFrames, width, height } = useVideoConfig();
  const isPortrait = height >= width;

  const sb = storyboardRaw as unknown as StoryboardData;
  const captions = captionsRaw as unknown as CaptionWord[];
  const manifest = manifestRaw as unknown as ManifestEntry[];
  const scenes = sb.scenes || [];

  const theme = sb.creative_direction?.visual_theme;
  const primary = theme?.primary_hex || DEFAULT_PRIMARY;
  const accent = theme?.accent_hex || DEFAULT_ACCENT;
  const bg = theme?.bg_hex || DEFAULT_BG;
  const fontStack = pickFontStack(theme?.typography_style);

  const hasVoiceover = Boolean(sb.has_voiceover);
  const hasBgm = Boolean(sb.has_bgm);
  const hasBrandLogo = Boolean(sb.has_brand_logo);

  let cursor = 0;
  const scheduled = scenes.map((scene: StoryScene, idx: number) => {
    const isLast = idx === scenes.length - 1;
    const rawFrames = Math.max(30, Math.round((scene.duration_sec || 4) * fps));
    const from = cursor;
    const durFrames = isLast ? Math.max(30, durationInFrames - from) : rawFrames;
    cursor += rawFrames;
    const m = manifest[idx];
    const clipPath = m?.clipPath || scene.broll_file || '';
    const sfxPath = m?.sfxPath || '';
    return { scene, from, durFrames, clipPath, sfxPath, isLast };
  });

  const driftX = Math.sin(frame / 26) * 22;
  const driftY = Math.cos(frame / 32) * 16;
  const grainX = (frame * 19) % 48;
  const grainY = (frame * 29) % 48;

  return (
    <AbsoluteFill style={{ backgroundColor: bg, fontFamily: fontStack, overflow: 'hidden' }}>
      {hasVoiceover ? <Audio src={staticFile('voiceover.mp3')} volume={1} /> : null}
      {hasBgm ? <Audio src={staticFile('bgm.mp3')} volume={0.68} /> : null}

      {scheduled.map((item, idx: number) => (
        <React.Fragment key={item.scene.id || idx}>
          <Sequence from={item.from} durationInFrames={item.isLast ? item.durFrames : item.durFrames + 8}>
            <SceneView
              scene={item.scene}
              clipPath={item.clipPath}
              primary={primary}
              accent={accent}
              index={idx}
              isPortrait={isPortrait}
            />
          </Sequence>
          {item.sfxPath ? (
            <Sequence from={item.from} durationInFrames={Math.min(45, Math.max(15, item.durFrames))}>
              <Audio src={staticFile(item.sfxPath)} volume={0.5} />
            </Sequence>
          ) : null}
        </React.Fragment>
      ))}

      <div
        style={{
          position: 'absolute',
          inset: -90,
          transform: `translate(${driftX}px, ${driftY}px)`,
          background: `radial-gradient(circle at 50% 34%, ${primary}22 0%, ${accent}16 45%, rgba(0,0,0,0.42) 100%)`,
          pointerEvents: 'none',
          zIndex: 12,
        }}
      />

      <div
        style={{
          position: 'absolute',
          inset: -64,
          opacity: 0.06,
          pointerEvents: 'none',
          zIndex: 14,
          transform: `translate(${grainX}px, ${grainY}px)`,
          backgroundImage:
            'radial-gradient(rgba(255,255,255,0.65) 1px, transparent 1px), radial-gradient(rgba(255,255,255,0.45) 1px, transparent 1px)',
          backgroundSize: '18px 18px',
          backgroundPosition: '0 0, 9px 9px',
        }}
      />

      <div
        style={{
          position: 'absolute',
          top: isPortrait ? 64 : 36,
          left: 48,
          display: 'flex',
          alignItems: 'center',
          gap: 10,
          padding: '8px 18px',
          borderRadius: 999,
          backgroundColor: 'rgba(9, 11, 18, 0.74)',
          border: '1px solid rgba(255, 255, 255, 0.22)',
          color: '#F8FAFC',
          fontSize: 19,
          fontWeight: 800,
          letterSpacing: 3,
          zIndex: 28,
        }}
      >
        {hasBrandLogo ? (
          <Img src={staticFile('brand_logo.png')} style={{ width: 24, height: 24, borderRadius: 6, objectFit: 'contain' }} />
        ) : null}
        <span>{WATERMARK}</span>
      </div>

      <KineticCaptions captions={captions} />

      <div style={{ position: 'absolute', top: 0, left: 0, right: 0, height: 8, backgroundColor: 'rgba(255,255,255,0.12)', zIndex: 45 }}>
        <div
          style={{
            width: `${interpolate(frame, [0, Math.max(1, durationInFrames - 1)], [0, 100])}%`,
            height: '100%',
            background: `linear-gradient(90deg, ${primary}, ${accent})`,
          }}
        />
      </div>
    </AbsoluteFill>
  );
};
