# “Hey Nova” to the first camera frame

The median time to the first frame was **623.3 ms in 2.0.8 and 622.2 ms in 2.0.9**, a difference of 1.1 ms across six trials per build. That is effectively even in this test. The **6.23 ms** target for a 100× speedup was missed.

## Method

The benchmark ran on one Android 15 x86_64 emulator with a virtual rear camera and host audio disabled. The same synthetic “Hey Nova” waveform was fed at the wake listener’s PCM input. Time starts at the final nonzero sample of the wake phrase and ends at the first fresh Camera2 frame received by the viewfinder’s TextureView, after a current-session capture begins. The recognizer, Android assistant handoff, and Camera2 preview all run normally. The first Launcher trial uses a fresh app process in an already warm emulator. The remaining five reopen the viewfinder.

## Wake and camera timings

| Stage | 2.0.8 median | 2.0.9 median |
| --- | ---: | ---: |
| Phrase end to detection | 151.5 ms | 107.9 ms |
| Activity entry to Camera2 open call | 74.1 ms | 38.3 ms |
| Camera2 open call to configured session | 53.3 ms | 158.9 ms |
| Phrase end to first fresh frame | 623.3 ms | 622.2 ms |

Recognition finished about 44 ms sooner. The viewfinder called Camera2 sooner as well, while camera session configuration took longer in the 2.0.9 runs. Each stage is reported as its own median.

## Time to first frame by trial

| Trial | 2.0.8 | 2.0.9 |
| --- | ---: | ---: |
| Launcher 1 · Fresh app process | 927.5 ms | 830.2 ms |
| Launcher 2 | 651.1 ms | 655.7 ms |
| Launcher 3 | 581.1 ms | 462.4 ms |
| Settings 1 | 595.6 ms | 468.6 ms |
| Settings 2 | 819.8 ms | 630.7 ms |
| Settings 3 | 494.8 ms | 613.8 ms |
| Median, all six | **623.3 ms** | **622.2 ms** |
| Median, five warm opens | **595.6 ms** | **613.8 ms** |

Android’s direct Assist action bypassed wake recognition. In three 2.0.8 control runs, Camera2 API invocation to first fresh frame took **405, 377, and 363 ms**. From camera session configuration to first frame, the same runs took **321, 312, and 245 ms**. These measurements characterize this emulator and fixture. Samsung latency and the minimum possible startup time require separate evidence.

## Why wait for 50 ms of quiet?

The production settings read audio in 50 ms chunks. In offline replay, reducing the quiet requirement from 100 to 50 ms improved the fastest recognition among seven standalone “Hey Nova” clips from 98 to 48 ms after the final active sample. Both medians were 134 ms. Both settings detected all seven wakes and rejected all 88 nonwake clips. With zero quiet and the same 50 ms reads, one clip triggered 2 ms before the phrase ended. The 50 ms quiet setting had zero such early triggers.

A separate 25 ms read experiment found more pre-end triggers at zero quiet. These offline replay results measure recognition timing alone.
