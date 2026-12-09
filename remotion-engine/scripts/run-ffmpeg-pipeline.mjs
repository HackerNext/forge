import fs from 'node:fs';
import path from 'node:path';
import { execFileSync } from 'node:child_process';

function parseArgs(argv) {
  const args = {};
  for (let i = 0; i < argv.length; i += 2) {
    const key = argv[i]?.replace(/^--/, '');
    const val = argv[i + 1];
    if (key) args[key] = val;
  }
  return args;
}

function runCmd(bin, cmdArgs) {
  return execFileSync(bin, cmdArgs, { encoding: 'utf8', stdio: ['ignore', 'pipe', 'pipe'] });
}

function formatSrtTime(sec) {
  const totalMs = Math.max(0, Math.round(sec * 1000));
  const ms = totalMs % 1000;
  const totalSec = Math.floor(totalMs / 1000);
  const s = totalSec % 60;
  const totalMin = Math.floor(totalSec / 60);
  const m = totalMin % 60;
  const h = Math.floor(totalMin / 60);
  const pad = (n, w = 2) => String(n).padStart(w, '0');
  return `${pad(h)}:${pad(m)}:${pad(s)},${pad(ms, 3)}`;
}

function buildSrtFile(cues, destPath) {
  const blocks = cues.map((cue, idx) => {
    return `${idx + 1}\n${formatSrtTime(cue.startSec)} --> ${formatSrtTime(cue.endSec)}\n${cue.text}\n`;
  });
  fs.writeFileSync(destPath, blocks.join('\n'), 'utf8');
}

function main() {
  const args = parseArgs(process.argv.slice(2));
  const jobId = args['job-id'] || 'manual';
  const mode = args['mode'] || 'remotion_then_ffmpeg';
  const codec = args['codec'] || 'h264';
  const crf = args['crf'] || '18';
  const fps = Number(args['fps'] || 30);
  const width = Number(args['width'] || 1080);
  const height = Number(args['height'] || 1920);

  const outDir = path.resolve('out');
  const framesDir = path.join(outDir, 'frames');
  fs.mkdirSync(framesDir, { recursive: true });

  const pipelinePath = path.resolve('ffmpeg', 'pipeline.json');
  const pipeline = fs.existsSync(pipelinePath)
    ? JSON.parse(fs.readFileSync(pipelinePath, 'utf8'))
    : {};

  let ext = 'mp4';
  if (codec === 'vp8') ext = 'webm';
  if (codec === 'gif') ext = 'gif';

  let inputPath = path.join(outDir, `remotion_raw.${ext}`);
  if (mode === 'ffmpeg_only') {
    const assetCandidate = pipeline.inputAssetPath
      ? path.resolve(pipeline.inputAssetPath)
      : '';
    if (assetCandidate && fs.existsSync(assetCandidate)) {
      inputPath = assetCandidate;
    } else {
      // Fallback: synthesize a crisp color test source if no clip asset is attached
      const synthPath = path.join(outDir, 'synthetic_source.mp4');
      runCmd('ffmpeg', [
        '-y',
        '-f', 'lavfi',
        '-i', `color=c=#0A0B0F:s=${width}x${height}:d=6:r=${fps}`,
        '-f', 'lavfi',
        '-i', 'anullsrc=channel_layout=stereo:sample_rate=44100',
        '-shortest',
        '-c:v', 'libx264',
        '-pix_fmt', 'yuv420p',
        '-c:a', 'aac',
        synthPath,
      ]);
      inputPath = synthPath;
    }
  }

  if (!fs.existsSync(inputPath)) {
    throw new Error(`Input render artifact not found at ${inputPath}`);
  }

  const probeRaw = runCmd('ffprobe', [
    '-v', 'quiet',
    '-print_format', 'json',
    '-show_format',
    '-show_streams',
    inputPath,
  ]);
  const probeIn = JSON.parse(probeRaw);
  const hasAudio = (probeIn.streams || []).some((s) => s.codec_type === 'audio');
  const rawDuration = Number(probeIn.format?.duration || 5.0);

  const finalOutPath = path.join(outDir, `output.${ext}`);

  if (ext === 'gif' || mode === 'remotion_only') {
    fs.copyFileSync(inputPath, finalOutPath);
  } else {
    const ffArgs = ['-y'];
    const trimStart = Number(pipeline.trimStartSec || 0);
    const trimEnd = pipeline.trimEndSec != null ? Number(pipeline.trimEndSec) : null;

    if (trimStart > 0) {
      ffArgs.push('-ss', String(trimStart));
    }
    if (trimEnd != null && trimEnd > trimStart) {
      ffArgs.push('-to', String(trimEnd));
    }

    ffArgs.push('-i', inputPath);

    const vFilters = [];
    const speed = Number(pipeline.speedFactor || 1.0);
    if (Math.abs(speed - 1.0) > 0.01 && speed >= 0.25 && speed <= 4.0) {
      vFilters.push(`setpts=${(1 / speed).toFixed(4)}*PTS`);
    }

    vFilters.push(`scale=${width}:${height}:force_original_aspect_ratio=decrease`);
    vFilters.push(`pad=${width}:${height}:(ow-iw)/2:(oh-ih)/2:color=#0A0B0F`);
    vFilters.push(`fps=${fps}`);

    const cg = pipeline.colorGrade || {};
    const b = Number(cg.brightness ?? 0.0);
    const c = Number(cg.contrast ?? 1.0);
    const s = Number(cg.saturation ?? 1.0);
    if (Math.abs(b) > 0.001 || Math.abs(c - 1.0) > 0.001 || Math.abs(s - 1.0) > 0.001) {
      vFilters.push(`eq=brightness=${b.toFixed(3)}:contrast=${c.toFixed(3)}:saturation=${s.toFixed(3)}`);
    }
    if (cg.vignette === true) {
      vFilters.push('vignette=angle=PI/5');
    }

    const effectiveDur = Math.max(
      0.5,
      ((trimEnd != null && trimEnd > trimStart ? trimEnd : rawDuration) - trimStart) / speed
    );
    const fadeIn = Number(pipeline.fadeInSec || 0);
    const fadeOut = Number(pipeline.fadeOutSec || 0);
    if (fadeIn > 0) {
      vFilters.push(`fade=t=in:st=0:d=${fadeIn.toFixed(2)}`);
    }
    if (fadeOut > 0 && effectiveDur > fadeOut + 0.2) {
      const fadeOutStart = Math.max(0, effectiveDur - fadeOut);
      vFilters.push(`fade=t=out:st=${fadeOutStart.toFixed(2)}:d=${fadeOut.toFixed(2)}`);
    }

    const subtitles = Array.isArray(pipeline.subtitles) ? pipeline.subtitles : [];
    if (subtitles.length > 0) {
      const srtPath = path.join(outDir, 'captions.srt');
      buildSrtFile(subtitles, srtPath);
      const escapedSrt = srtPath.replace(/\\/g, '/').replace(/:/g, '\\:');
      vFilters.push(
        `subtitles='${escapedSrt}':force_style='FontSize=18,PrimaryColour=&H00FFFFFF,OutlineColour=&H000A0B0F,Outline=2,Alignment=2,MarginV=48'`
      );
    }

    ffArgs.push('-vf', vFilters.join(','));

    if (hasAudio) {
      const aFilters = [];
      if (Math.abs(speed - 1.0) > 0.01 && speed >= 0.5 && speed <= 2.0) {
        aFilters.push(`atempo=${speed.toFixed(3)}`);
      }
      if (pipeline.normalizeAudio === true) {
        aFilters.push('loudnorm=I=-16:TP=-1.5:LRA=11');
      }
      if (aFilters.length > 0) {
        ffArgs.push('-af', aFilters.join(','));
      }
    }

    if (codec === 'h265') {
      ffArgs.push('-c:v', 'libx265', '-crf', String(crf), '-tag:v', 'hvc1');
    } else if (codec === 'vp8') {
      ffArgs.push('-c:v', 'libvpx', '-crf', String(crf), '-b:v', '2M');
    } else {
      ffArgs.push('-c:v', 'libx264', '-preset', 'medium', '-crf', String(crf), '-pix_fmt', 'yuv420p');
    }

    if (hasAudio) {
      ffArgs.push('-c:a', codec === 'vp8' ? 'libvorbis' : 'aac', '-b:a', '192k');
    }
    ffArgs.push('-movflags', '+faststart', finalOutPath);

    runCmd('ffmpeg', ffArgs);
  }

  const finalProbeRaw = runCmd('ffprobe', [
    '-v', 'quiet',
    '-print_format', 'json',
    '-show_format',
    '-show_streams',
    finalOutPath,
  ]);
  fs.writeFileSync(path.join(outDir, 'probe.json'), finalProbeRaw, 'utf8');

  const finalProbe = JSON.parse(finalProbeRaw);
  const outDuration = Number(finalProbe.format?.duration || 4.0);
  const sampleFractions = [0.2, 0.45, 0.7, 0.92];
  sampleFractions.forEach((frac, idx) => {
    const ts = Math.max(0, Math.min(outDuration - 0.1, outDuration * frac));
    const frameOut = path.join(framesDir, `frame_${idx + 1}.png`);
    try {
      runCmd('ffmpeg', [
        '-y',
        '-ss', ts.toFixed(2),
        '-i', finalOutPath,
        '-frames:v', '1',
        '-q:v', '2',
        frameOut,
      ]);
    } catch {
      // Non-fatal if video is ultra-short
    }
  });

  const videoStream = (finalProbe.streams || []).find((s) => s.codec_type === 'video') || {};
  const audioStream = (finalProbe.streams || []).find((s) => s.codec_type === 'audio');

  const report = {
    jobId,
    status: 'completed',
    stage: 'finished',
    outputFile: path.basename(finalOutPath),
    durationSec: outDuration,
    width: videoStream.width || width,
    height: videoStream.height || height,
    videoCodec: videoStream.codec_name || codec,
    hasAudio: Boolean(audioStream),
    fileSizeBytes: fs.statSync(finalOutPath).size,
    framesExtracted: fs.readdirSync(framesDir).filter((f) => f.endsWith('.png')).length,
  };

  fs.writeFileSync(path.join(outDir, 'render_report.json'), JSON.stringify(report, null, 2), 'utf8');
  console.log('Forge render completed:', JSON.stringify(report));
}

try {
  main();
} catch (err) {
  const outDir = path.resolve('out');
  fs.mkdirSync(outDir, { recursive: true });
  const msg = err?.stderr?.toString() || err?.message || String(err);
  fs.writeFileSync(
    path.join(outDir, 'diagnostics.json'),
    JSON.stringify({ stage: 'ffmpeg_post', exitCode: 1, message: msg.slice(-12000) }, null, 2),
    'utf8'
  );
  fs.writeFileSync(
    path.join(outDir, 'render_report.json'),
    JSON.stringify({ status: 'failed', stage: 'ffmpeg_post', error: msg.slice(-4000) }, null, 2),
    'utf8'
  );
  console.error('Forge FFmpeg pipeline error:', msg);
  process.exit(1);
}
