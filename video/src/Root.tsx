import React from 'react';
import {Composition} from 'remotion';
import {Welcome, totalFrames, FPS, Cut, Cut45, cutFrames, OPENER_FRAMES} from './Video';
export const Root: React.FC = () => (
  <>
    <Composition id="Welcome" component={Welcome} durationInFrames={totalFrames} fps={FPS} width={1080} height={1920} />
    {/* the short social cut: talk, tidy, finish, float, and an end card */}
    <Composition id="Cut" component={Cut} durationInFrames={cutFrames} fps={FPS} width={1080} height={1920} />
    {/* the same cut at 4:5, for feeds that crop tall video */}
    <Composition id="Cut45" component={Cut45} durationInFrames={OPENER_FRAMES + cutFrames} fps={FPS} width={1080} height={1350} />
  </>
);
