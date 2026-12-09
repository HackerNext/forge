import React from 'react';
import {
  AbsoluteFill,
  interpolate,
  spring,
  useCurrentFrame,
  useVideoConfig,
} from 'remotion';

export interface MainCompositionProps {
  title: string;
  subtitle: string;
  accentColor: string;
  secondaryColor: string;
  backgroundColor: string;
}

export const MainComposition: React.FC<MainCompositionProps> = ({
  title,
  subtitle,
  accentColor,
  secondaryColor,
  backgroundColor,
}) => {
  const frame = useCurrentFrame();
  const { fps, durationInFrames } = useVideoConfig();

  const titleSpring = spring({
    frame,
    fps,
    config: { damping: 14, stiffness: 120 },
  });

  const subtitleOpacity = interpolate(frame, [18, 40], [0, 1], {
    extrapolateLeft: 'clamp',
    extrapolateRight: 'clamp',
  });

  const progress = interpolate(frame, [0, durationInFrames - 1], [0, 100], {
    extrapolateLeft: 'clamp',
    extrapolateRight: 'clamp',
  });

  const glowScale = 1 + Math.sin(frame / 18) * 0.08;

  return (
    <AbsoluteFill
      style={{
        backgroundColor,
        justifyContent: 'center',
        alignItems: 'center',
        fontFamily: 'system-ui, -apple-system, sans-serif',
        overflow: 'hidden',
      }}
    >
      <div
        style={{
          position: 'absolute',
          width: 680,
          height: 680,
          borderRadius: '50%',
          background: `radial-gradient(circle, ${accentColor}40 0%, ${secondaryColor}18 45%, transparent 72%)`,
          transform: `scale(${glowScale})`,
          filter: 'blur(32px)',
        }}
      />

      <div
        style={{
          zIndex: 2,
          textAlign: 'center',
          padding: '0 72px',
          transform: `translateY(${(1 - titleSpring) * 48}px) scale(${0.92 + titleSpring * 0.08})`,
          opacity: titleSpring,
        }}
      >
        <div
          style={{
            display: 'inline-block',
            padding: '10px 24px',
            borderRadius: 999,
            border: `2px solid ${accentColor}88`,
            color: accentColor,
            fontSize: 24,
            fontWeight: 700,
            letterSpacing: 4,
            marginBottom: 28,
          }}
        >
          REMOTION + FFMPEG
        </div>

        <h1
          style={{
            color: '#F8FAFC',
            fontSize: 88,
            fontWeight: 900,
            lineHeight: 1.05,
            margin: 0,
            letterSpacing: -2,
          }}
        >
          {title}
        </h1>

        <p
          style={{
            color: '#94A3B8',
            fontSize: 36,
            fontWeight: 500,
            marginTop: 24,
            opacity: subtitleOpacity,
          }}
        >
          {subtitle}
        </p>
      </div>

      <div
        style={{
          position: 'absolute',
          bottom: 96,
          left: 96,
          right: 96,
          height: 8,
          borderRadius: 999,
          backgroundColor: '#1E293B',
          overflow: 'hidden',
        }}
      >
        <div
          style={{
            width: `${progress}%`,
            height: '100%',
            background: `linear-gradient(90deg, ${accentColor}, ${secondaryColor})`,
          }}
        />
      </div>
    </AbsoluteFill>
  );
};
