import React from 'react';
import {Composition} from 'remotion';
import {Welcome, totalFrames, FPS, Cut, cutFrames} from './Video';
export const Root: React.FC = () => (
  <>
    <Composition id="Welcome" component={Welcome} durationInFrames={totalFrames} fps={FPS} width={1080} height={1920} />
    {/* the short social cut: talk, tidy, finish, float, and an end card */}
    <Composition id="Cut" component={Cut} durationInFrames={cutFrames} fps={FPS} width={1080} height={1920} />
  </>
);
