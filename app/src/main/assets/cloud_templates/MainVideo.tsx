import React from 'react';
import {
  AbsoluteFill,
  interpolate,
  spring,
  useCurrentFrame,
  useVideoConfig,
} from 'remotion';

const easeOutExpo = (x: number): number => (x >= 1 ? 1 : 1 - Math.pow(2, -10 * x));

export const MainVideo: React.FC = () => {
  const frame = useCurrentFrame();
  const { fps, durationInFrames } = useVideoConfig();

  const enterSpring = spring({ frame, fps, config: { damping: 14, stiffness: 120 } });
  const expo = easeOutExpo(Math.min(1, frame / 24));
  const progress = interpolate(frame, [0, Math.max(1, durationInFrames - 1)], [0, 100]);

  return (
    <AbsoluteFill
      style={{
        backgroundColor: '#090B12',
        justifyContent: 'center',
        alignItems: 'center',
        fontFamily: 'system-ui, -apple-system, sans-serif',
      }}
    >
      <div
        style={{
          textAlign: 'center',
          padding: 72,
          opacity: enterSpring,
          transform: `translateY(${(1 - expo) * 44}px) scale(${0.92 + enterSpring * 0.08})`,
        }}
      >
        <h1 style={{ color: '#F8FAFC', fontSize: 84, fontWeight: 900, margin: 0 }}>
          FORGE STUDIO
        </h1>
        <p style={{ color: '#94A3B8', fontSize: 34, marginTop: 20 }}>
          Autonomous Remotion + FFmpeg Cloud Engine
        </p>
      </div>
      <div style={{ position: 'absolute', top: 0, left: 0, right: 0, height: 8, backgroundColor: '#1E293B' }}>
        <div
          style={{
            width: `${progress}%`,
            height: '100%',
            background: 'linear-gradient(90deg, #FF6B4A, #38BDF8)',
          }}
        />
      </div>
    </AbsoluteFill>
  );
};
