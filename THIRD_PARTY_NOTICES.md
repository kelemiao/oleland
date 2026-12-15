# Third-party notices

Oleland contains code derived from the projects listed below.
Their licence texts are reproduced here in full, as those licences require.

## Simulatica

- Project: **Simulatica** — <https://github.com/hotpad100c/simulatica>
- Used revision: branch `New Horizon` ("workshop" kernel), commit `c708e76`
- Licence: MIT
- Copyright (c) 2026 Ryan100C

Oleland's sandbox kernel is a port of Simulatica's "workshop" kernel to Minecraft 1.21.11
and to a different content source (a snapshot of the real world instead of a Litematica
schematic). The kernel design that Oleland borrows includes:

- running a local `IntegratedServer` inside the client and logging into it over the vanilla
  memory channel, while the connection to the real server is kept alive;
- switching `Minecraft.level` / `Minecraft.player` / `Minecraft.gameMode` between the real
  session and the local one;
- gating packets of the real connection and rescoping tasks queued on the client thread;
- per-connection copies of registry tags and server resource pack ownership;
- isolating Fabric API's client networking singletons.

The file correspondence is maintained in [`docs/porting-1.21.11.md`](docs/porting-1.21.11.md).

### Licence text

```
MIT License

Copyright (c) 2026 Ryan100C

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

## TimeStopClock

- Project: **TimeStopClock** <https://github.com/Suel-ki/TimeStopClock>
- Licence: MIT
- Copyright (c) 2025 Suel_ki

`assets/oleland/sounds/the_world.ogg` is `dio_the_world.ogg` from TimeStopClock.
Oleland's time-stop presentation (desaturation / flash / vignette post effect and
its timeline) is modelled on TimeStopClock's `DesaturateShader`.

```
MIT License

Copyright (c) 2025 Suel_ki

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```
