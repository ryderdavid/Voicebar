## Decisions

**The button covers Gboard's mic by itself.** The overlay window is already translucent. A 36 dp circle is larger than Gboard's 24 dp glyph. The whole key still takes the tap, so Gboard's mic can't be pressed by accident. The mic-key style no longer needs a screenshot of Gboard's color; the bar style still does.

**Shorter wait, then one more check.** Hold 150 ms, then the existing two matching observations 100 ms apart. Because the old hold guarded against the slide-in, positions are read again at 650 ms; a button in the wrong place is retired and placed afresh. A row that changes from toolbar to suggestions does not count as wrong. The fallback bubble keeps the 500 ms wait, since a key tree that is still loading looks the same as one without a mic. Entrance 180 ms.

**Solarized is a whole palette, not another hue.** Its cream (CIELAB hue about 95°) is one of the hues left out on purpose, so adding a hue would bring back gold and olive keys. A background near Solarized's selects fixed colors with the blue accent, whatever accent was found on screen. The light test is a narrow cream hue and chroma range, because apps draw raised cards in lighter creams; the dark test is closeness to base03/base02.

**Mode.** The system's light or dark still decides, unless "follow the app" is on, as for any other color.

**Contrast.** The blue is a step deeper (light) or lighter (dark) than Solarized's #268BD2 so icons on it reach 4.5:1, and text uses base02/base2.

## Risks

Gboard themes that draw a disc behind the mic could show an edge. Checked on the phone.
