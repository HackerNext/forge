import React from 'react';
import {
  AbsoluteFill,
  Audio,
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

interface CaptionWord {
  word: string;
  startSec: number;
  endSec: number;
}

interface VisualSpec {
  metric?: string;
  metric_label?: string;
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
  visual_type?: string;
  visual_spec?: VisualSpec;
  camera_motion?: string;
  sfx_cue?: string;
  broll_file?: string;
}

interface StoryboardData {
  title: string;
  has_voiceover?: boolean;
  has_bgm?: boolean;
  scenes: StoryScene[];
}

interface ManifestEntry {
  sceneId: string;
  clipPath: string;
  sfxPath?: string;
}

const PRIMARY = '#FF6B4A';
const ACCENT = '#38BDF8';
const BG = '#090B12';
const WATERMARK = 'FORGE STUDIO';
const FONT_STACK = "'Inter', system-ui, -apple-system, sans-serif";

const easeOutExpo = (x: number): number => (x >= 1 ? 1 : 1 - Math.pow(2, -10 * x));

const KineticCaptions: React.FC<{ isPortrait: boolean }> = ({ isPortrait }) => {
  const frame = useCurrentFrame();
  const { fps } = useVideoConfig();
  const currentSec = frame / fps;
  const words = captionsRaw as CaptionWord[];
  if (!words || words.length === 0) return null;

  let activeIdx = words.findIndex((w) => currentSec >= w.startSec && currentSec <= w.endSec + 0.16);
  if (activeIdx < 0) {
    for (let i = words.length - 1; i >= 0; i--) {
      if (words[i].startSec <= currentSec) {
        activeIdx = i;
        break;
      }
    }
  }
  if (activeIdx < 0) return null;

  const chunkSize = 4;
  const chunkStart = Math.floor(activeIdx / chunkSize) * chunkSize;
  const chunkWords = words.slice(chunkStart, chunkStart + chunkSize);

  return (
    <div
      style={{
        position: 'absolute',
        bottom: isPortrait ? 168 : 72,
        left: 0,
        right: 0,
        display: 'flex',
        justifyContent: 'center',
        pointerEvents: 'none',
        zIndex: 20,
      }}
    >
      <div
        style={{
          maxWidth: '86%',
          display: 'flex',
          flexWrap: 'wrap',
          justifyContent: 'center',
          alignItems: 'center',
          gap: '8px 14px',
          padding: '16px 26px',
          borderRadius: 24,
          backgroundColor: 'rgba(9, 11, 18, 0.80)',
          border: '1px solid rgba(255, 255, 255, 0.18)',
          boxShadow: '0 16px 40px rgba(0, 0, 0, 0.55)',
        }}
      >
        {chunkWords.map((w, idx) => {
          const globalIdx = chunkStart + idx;
          const isCurrent = globalIdx === activeIdx;
          const spoken = globalIdx <= activeIdx;
          return (
            <span
              key={`${w.startSec}-${idx}`}
              style={{
                color: isCurrent ? PRIMARY : spoken ? '#F8FAFC' : '#94A3B8',
                fontSize: isPortrait ? (isCurrent ? 44 : 38) : (isCurrent ? 38 : 34),
                fontWeight: 900,
                lineHeight: 1.15,
                letterSpacing: -0.4,
                wordBreak: 'break-word',
                overflowWrap: 'anywhere',
                textAlign: 'center',
                transform: isCurrent ? 'scale(1.07)' : 'scale(1)',
                textShadow: isCurrent ? `0 0 24px ${PRIMARY}66` : 'none',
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

const AnimatedSvgDiagram: React.FC<{ spec?: VisualSpec; accent: string; index: number }> = ({ spec, accent, index }) => {
  const frame = useCurrentFrame();
  const { fps } = useVideoConfig();
  const nodes = spec?.nodes && spec.nodes.length >= 2 ? spec.nodes.slice(0, 4) : ['PLAN', 'VOICE', 'MOTION', 'QA'];
  const sweep = interpolate(frame, [0, 48], [0, 1], { extrapolateLeft: 'clamp', extrapolateRight: 'clamp' });
  const orbitDeg = (frame * 1.4) % 360;
  const gradId = `forgePipeGrad-${index}`;

  return (
    <div style={{ width: '100%', maxWidth: 820, marginTop: 28, display: 'flex', flexDirection: 'column', alignItems: 'center' }}>
      <svg width="780" height="280" viewBox="0 0 780 280" style={{ maxWidth: '100%', height: 'auto' }}>
        <defs>
          <linearGradient id={gradId} x1="0%" y1="0%" x2="100%" y2="0%">
            <stop offset="0%" stopColor={PRIMARY} />
            <stop offset="100%" stopColor={ACCENT} />
          </linearGradient>
        </defs>
        <line
          x1="90"
          y1="140"
          x2={90 + 600 * sweep}
          y2="140"
          stroke={`url(#${gradId})`}
          strokeWidth="6"
          strokeLinecap="round"
        />
        {nodes.map((label, i) => {
          const cx = 90 + (i * 600) / Math.max(1, nodes.length - 1);
          const nodeSpring = spring({ frame: Math.max(0, frame - i * 6), fps, config: { damping: 14, stiffness: 130 } });
          const r = 46 * (0.4 + 0.6 * nodeSpring);
          const strokeDash = 2 * Math.PI * 56;
          return (
            <g key={label} opacity={nodeSpring}>
              <circle
                cx={cx}
                cy="140"
                r="56"
                fill="none"
                stroke={i % 2 === 0 ? PRIMARY : ACCENT}
                strokeWidth="2.5"
                strokeDasharray={`${strokeDash * 0.65} ${strokeDash}`}
                transform={`rotate(${orbitDeg + i * 45} ${cx} 140)`}
                opacity="0.7"
              />
              <circle cx={cx} cy="140" r={r} fill="rgba(15, 23, 42, 0.92)" stroke={accent} strokeWidth="3" />
              <text
                x={cx}
                y="146"
                fill="#F8FAFC"
                fontSize="16"
                fontWeight="800"
                textAnchor="middle"
                fontFamily="Inter, system-ui, sans-serif"
              >
                {label.slice(0, 9).toUpperCase()}
              </text>
            </g>
          );
        })}
      </svg>
    </div>
  );
};

const SplitComparisonGraphic: React.FC<{ spec?: VisualSpec }> = ({ spec }) => {
  const frame = useCurrentFrame();
  const { fps } = useVideoConfig();
  const leftSpring = spring({ frame, fps, config: { damping: 15, stiffness: 120 } });
  const rightSpring = spring({ frame: Math.max(0, frame - 8), fps, config: { damping: 14, stiffness: 130 } });
  const leftTitle = spec?.left_title || 'MANUAL EDIT';
  const rightTitle = spec?.right_title || 'FORGE AI';
  const leftPts = spec?.left_points && spec.left_points.length > 0 ? spec.left_points.slice(0, 3) : ['Slow timelines', 'Static templates'];
  const rightPts = spec?.right_points && spec.right_points.length > 0 ? spec.right_points.slice(0, 3) : ['Spring physics', 'Ducked mix + QA'];

  return (
    <div style={{ width: '100%', maxWidth: 860, display: 'flex', gap: 20, marginTop: 28, justifyContent: 'center' }}>
      <div
        style={{
          flex: 1,
          padding: '24px 22px',
          borderRadius: 24,
          backgroundColor: 'rgba(15, 23, 42, 0.78)',
          border: '1px solid rgba(255,255,255,0.14)',
          opacity: leftSpring,
          transform: `translateX(${(1 - leftSpring) * -32}px)`,
          textAlign: 'left',
        }}
      >
        <div style={{ color: '#94A3B8', fontSize: 20, fontWeight: 800, letterSpacing: 2, marginBottom: 12 }}>{leftTitle}</div>
        {leftPts.map((pt, idx) => (
          <div key={idx} style={{ color: '#CBD5E1', fontSize: 26, fontWeight: 600, marginBottom: 8, wordBreak: 'break-word' }}>
            ✕ {pt}
          </div>
        ))}
      </div>
      <div
        style={{
          flex: 1,
          padding: '24px 22px',
          borderRadius: 24,
          backgroundColor: 'rgba(15, 23, 42, 0.88)',
          border: `2px solid ${ACCENT}`,
          boxShadow: `0 12px 32px ${ACCENT}28`,
          opacity: rightSpring,
          transform: `translateX(${(1 - rightSpring) * 32}px)`,
          textAlign: 'left',
        }}
      >
        <div style={{ color: ACCENT, fontSize: 20, fontWeight: 800, letterSpacing: 2, marginBottom: 12 }}>{rightTitle}</div>
        {rightPts.map((pt, idx) => (
          <div key={idx} style={{ color: '#F8FAFC', fontSize: 26, fontWeight: 700, marginBottom: 8, wordBreak: 'break-word' }}>
            ✓ {pt}
          </div>
        ))}
      </div>
    </div>
  );
};

const BrollHudGraphic: React.FC<{ spec?: VisualSpec; accent: string }> = ({ spec, accent }) => {
  const frame = useCurrentFrame();
  const { fps } = useVideoConfig();
  const bars = [0.45, 0.82, 0.65, 0.94, 0.58, 0.88, 0.72, 0.96, 0.62, 0.78];
  const cardSpring = spring({ frame: Math.max(0, frame - 6), fps, config: { damping: 14, stiffness: 125 } });
  const metric = spec?.metric || '60 FPS';
  const label = spec?.metric_label || 'TELEMETRY LOCK';

  return (
    <div
      style={{
        width: '100%',
        maxWidth: 780,
        marginTop: 28,
        padding: '22px 26px',
        borderRadius: 24,
        backgroundColor: 'rgba(9, 11, 18, 0.78)',
        border: `1px solid ${accent}66`,
        opacity: cardSpring,
        transform: `translateY(${(1 - cardSpring) * 24}px)`,
      }}
    >
      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 16 }}>
        <span style={{ color: accent, fontSize: 20, fontWeight: 800, letterSpacing: 2 }}>{label}</span>
        <span style={{ color: '#F8FAFC', fontSize: 32, fontWeight: 900 }}>{metric}</span>
      </div>
      <svg width="700" height="84" viewBox="0 0 700 84" style={{ width: '100%', height: 'auto' }}>
        {bars.map((baseH, idx) => {
          const wave = 0.5 + 0.5 * Math.sin(frame * 0.22 + idx * 0.75);
          const h = Math.max(14, Math.round(74 * baseH * (0.45 + 0.55 * wave)));
          return (
            <rect
              key={idx}
              x={idx * 70 + 8}
              y={80 - h}
              width="48"
              height={h}
              rx="8"
              fill={idx % 2 === 0 ? PRIMARY : ACCENT}
              opacity="0.9"
            />
          );
        })}
      </svg>
    </div>
  );
};

const TakeawayListGraphic: React.FC<{ spec?: VisualSpec; accent: string }> = ({ spec, accent }) => {
  const frame = useCurrentFrame();
  const { fps } = useVideoConfig();
  const items = spec?.items && spec.items.length > 0
    ? spec.items.slice(0, 3)
    : ['Clean spoken narration', 'Custom spring motion', 'Auto-ducked audio mix'];

  return (
    <div style={{ width: '100%', maxWidth: 820, marginTop: 26, display: 'flex', flexDirection: 'column', gap: 14 }}>
      {items.map((item, idx) => {
        const s = spring({ frame: Math.max(0, frame - idx * 7), fps, config: { damping: 14, stiffness: 130 } });
        return (
          <div
            key={idx}
            style={{
              display: 'flex',
              alignItems: 'center',
              gap: 16,
              padding: '16px 22px',
              borderRadius: 18,
              backgroundColor: 'rgba(15, 23, 42, 0.84)',
              border: `1px solid ${accent}55`,
              opacity: s,
              transform: `translateY(${(1 - s) * 26}px)`,
              textAlign: 'left',
            }}
          >
            <div
              style={{
                width: 34,
                height: 34,
                borderRadius: 999,
                backgroundColor: idx % 2 === 0 ? PRIMARY : ACCENT,
                color: '#090B12',
                fontSize: 20,
                fontWeight: 900,
                display: 'flex',
                alignItems: 'center',
                justifyContent: 'center',
                flexShrink: 0,
              }}
            >
              {idx + 1}
            </div>
            <span style={{ color: '#F8FAFC', fontSize: 28, fontWeight: 700, wordBreak: 'break-word', overflowWrap: 'anywhere' }}>
              {item}
            </span>
          </div>
        );
      })}
    </div>
  );
};

const HookClockBadge: React.FC<{ spec?: VisualSpec; accent: string }> = ({ spec, accent }) => {
  const frame = useCurrentFrame();
  const { fps } = useVideoConfig();
  const pop = spring({ frame: Math.max(0, frame - 6), fps, config: { damping: 13, stiffness: 140 } });
  const sweepDeg = interpolate(frame, [0, 60], [0, 360], { extrapolateRight: 'extend' });
  const metric = spec?.metric || 'AI';
  const label = spec?.metric_label || 'DIRECTOR ACTIVE';

  return (
    <div style={{ marginTop: 28, display: 'flex', alignItems: 'center', gap: 22, padding: '16px 26px', borderRadius: 24, backgroundColor: 'rgba(9,11,18,0.78)', border: `1px solid ${accent}66`, opacity: pop, transform: `scale(${0.9 + 0.1 * pop})` }}>
      <svg width="86" height="86" viewBox="0 0 86 86">
        <circle cx="43" cy="43" r="36" fill="none" stroke="rgba(255,255,255,0.16)" strokeWidth="6" />
        <circle
          cx="43"
          cy="43"
          r="36"
          fill="none"
          stroke={accent}
          strokeWidth="6"
          strokeDasharray="140 230"
          strokeLinecap="round"
          transform={`rotate(${sweepDeg} 43 43)`}
        />
        <line x1="43" y1="43" x2="43" y2="20" stroke="#F8FAFC" strokeWidth="4" strokeLinecap="round" transform={`rotate(${sweepDeg * 0.5} 43 43)`} />
      </svg>
      <div style={{ textAlign: 'left' }}>
        <div style={{ color: accent, fontSize: 40, fontWeight: 900, lineHeight: 1 }}>{metric}</div>
        <div style={{ color: '#CBD5E1', fontSize: 18, fontWeight: 700, letterSpacing: 2, marginTop: 4 }}>{label}</div>
      </div>
    </div>
  );
};

const SceneView: React.FC<{ scene: StoryScene; clipPath: string; index: number; isPortrait: boolean }> = ({
  scene,
  clipPath,
  index,
  isPortrait,
}) => {
  const frame = useCurrentFrame();
  const { fps, durationInFrames } = useVideoConfig();

  const enter = spring({ frame, fps, config: { damping: 14, stiffness: 125, mass: 0.9 } });
  const expo = easeOutExpo(Math.min(1, frame / 20));
  const exitAlpha = interpolate(frame, [Math.max(1, durationInFrames - 8), durationInFrames], [1, 0], {
    extrapolateLeft: 'clamp',
    extrapolateRight: 'clamp',
  });

  const motion = scene.camera_motion || 'ken-burns-in';
  const brollScale = motion === 'ken-burns-out'
    ? interpolate(frame, [0, Math.max(1, durationInFrames)], [1.14, 1.0])
    : motion === 'punch-in'
      ? interpolate(frame, [0, Math.min(18, durationInFrames), durationInFrames], [1.0, 1.12, 1.18])
      : interpolate(frame, [0, Math.max(1, durationInFrames)], [1.0, 1.12]);
  const brollTranslateY = motion === 'parallax-up'
    ? interpolate(frame, [0, Math.max(1, durationInFrames)], [18, -18])
    : 0;

  const accentColor = index % 2 === 0 ? PRIMARY : ACCENT;
  const vtype = scene.visual_type || 'kinetic_hook';

  return (
    <AbsoluteFill style={{ opacity: exitAlpha, overflow: 'hidden' }}>
      {clipPath ? (
        <AbsoluteFill style={{ transform: `scale(${brollScale}) translateY(${brollTranslateY}px)`, opacity: 0.56 }}>
          <OffthreadVideo
            src={staticFile(clipPath)}
            muted
            style={{ width: '100%', height: '100%', objectFit: 'cover' }}
          />
        </AbsoluteFill>
      ) : null}

      <AbsoluteFill
        style={{
          background: 'linear-gradient(180deg, rgba(9,11,18,0.68) 0%, rgba(9,11,18,0.42) 45%, rgba(9,11,18,0.86) 100%)',
          pointerEvents: 'none',
        }}
      />

      <AbsoluteFill
        style={{
          justifyContent: 'center',
          alignItems: 'center',
          paddingLeft: 56,
          paddingRight: 56,
          paddingTop: isPortrait ? 130 : 64,
          paddingBottom: isPortrait ? 310 : 170,
        }}
      >
        <div
          style={{
            width: '100%',
            maxWidth: '90%',
            display: 'flex',
            flexDirection: 'column',
            alignItems: 'center',
            textAlign: 'center',
            opacity: enter,
            transform: `translateY(${(1 - expo) * 44}px) scale(${0.93 + enter * 0.07})`,
          }}
        >
          <div
            style={{
              display: 'inline-block',
              padding: '8px 22px',
              borderRadius: 999,
              border: `2px solid ${accentColor}`,
              color: accentColor,
              fontSize: 21,
              fontWeight: 800,
              letterSpacing: 3,
              marginBottom: 20,
              backgroundColor: 'rgba(9, 11, 18, 0.72)',
            }}
          >
            {`0${index + 1} · ${vtype.split('_').join(' ').toUpperCase()}`}
          </div>

          <h1
            style={{
              color: '#F8FAFC',
              fontSize: isPortrait ? 74 : 68,
              fontWeight: 900,
              lineHeight: 1.06,
              margin: 0,
              maxWidth: '92%',
              wordBreak: 'break-word',
              overflowWrap: 'anywhere',
              textShadow: '0 10px 32px rgba(0, 0, 0, 0.72)',
            }}
          >
            {scene.headline}
          </h1>

          {scene.subtext ? (
            <p
              style={{
                color: '#E2E8F0',
                fontSize: isPortrait ? 32 : 28,
                fontWeight: 500,
                lineHeight: 1.3,
                marginTop: 16,
                marginBottom: 0,
                maxWidth: '86%',
                wordBreak: 'break-word',
                overflowWrap: 'anywhere',
                opacity: interpolate(frame, [6, 18], [0, 1], { extrapolateLeft: 'clamp', extrapolateRight: 'clamp' }),
              }}
            >
              {scene.subtext}
            </p>
          ) : null}

          {vtype === 'svg_diagram' && <AnimatedSvgDiagram spec={scene.visual_spec} accent={accentColor} index={index} />}
          {vtype === 'split_comparison' && <SplitComparisonGraphic spec={scene.visual_spec} />}
          {vtype === 'broll_hud' && <BrollHudGraphic spec={scene.visual_spec} accent={accentColor} />}
          {vtype === 'takeaway_list' && <TakeawayListGraphic spec={scene.visual_spec} accent={accentColor} />}
          {vtype === 'kinetic_hook' && <HookClockBadge spec={scene.visual_spec} accent={accentColor} />}
        </div>
      </AbsoluteFill>
    </AbsoluteFill>
  );
};

export const MainVideo: React.FC = () => {
  const frame = useCurrentFrame();
  const { fps, durationInFrames, width, height } = useVideoConfig();
  const isPortrait = height >= width;
  const sb = storyboardRaw as StoryboardData;
  const manifest = manifestRaw as ManifestEntry[];
  const scenes = sb.scenes || [];

  const hasVoiceover = Boolean(sb.has_voiceover);
  const hasBgm = Boolean(sb.has_bgm);

  let cursor = 0;
  const scheduled = scenes.map((scene, idx) => {
    const durFrames = Math.max(30, Math.round((scene.duration_sec || 4) * fps));
    const from = cursor;
    cursor += durFrames;
    const m = manifest[idx];
    const clipPath = m?.clipPath || scene.broll_file || '';
    const sfxPath = m?.sfxPath || '';
    return { scene, from, durFrames, clipPath, sfxPath };
  });

  const driftX = Math.sin(frame / 26) * 16;
  const driftY = Math.cos(frame / 32) * 12;

  return (
    <AbsoluteFill style={{ backgroundColor: BG, fontFamily: FONT_STACK, overflow: 'hidden' }}>
      {hasVoiceover ? <Audio src={staticFile('voiceover.mp3')} volume={1} /> : null}
      {hasBgm ? <Audio src={staticFile('bgm.mp3')} volume={0.72} /> : null}

      {scheduled.map((item, idx) => (
        <React.Fragment key={item.scene.id || idx}>
          <Sequence from={item.from} durationInFrames={item.durFrames}>
            <SceneView
              scene={item.scene}
              clipPath={item.clipPath}
              index={idx}
              isPortrait={isPortrait}
            />
          </Sequence>
          {item.sfxPath ? (
            <Sequence from={item.from} durationInFrames={Math.min(45, Math.max(15, item.durFrames))}>
              <Audio src={staticFile(item.sfxPath)} volume={0.55} />
            </Sequence>
          ) : null}
        </React.Fragment>
      ))}

      <div
        style={{
          position: 'absolute',
          inset: -80,
          transform: `translate(${driftX}px, ${driftY}px)`,
          background: `radial-gradient(circle at 50% 35%, ${PRIMARY}1F 0%, ${ACCENT}14 42%, rgba(0,0,0,0.48) 100%)`,
          pointerEvents: 'none',
          zIndex: 10,
        }}
      />

      <div
        style={{
          position: 'absolute',
          top: isPortrait ? 64 : 36,
          left: 52,
          padding: '9px 20px',
          borderRadius: 999,
          backgroundColor: 'rgba(9, 11, 18, 0.72)',
          border: '1px solid rgba(255, 255, 255, 0.22)',
          color: '#F8FAFC',
          fontSize: 20,
          fontWeight: 800,
          letterSpacing: 3,
          zIndex: 25,
        }}
      >
        {WATERMARK}
      </div>

      <KineticCaptions isPortrait={isPortrait} />

      <div style={{ position: 'absolute', top: 0, left: 0, right: 0, height: 8, backgroundColor: 'rgba(255,255,255,0.12)', zIndex: 30 }}>
        <div
          style={{
            width: `${interpolate(frame, [0, Math.max(1, durationInFrames - 1)], [0, 100])}%`,
            height: '100%',
            background: `linear-gradient(90deg, ${PRIMARY}, ${ACCENT})`,
          }}
        />
      </div>
    </AbsoluteFill>
  );
};
