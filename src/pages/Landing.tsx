import { DesktopHeldPhoneHero } from "../components/DesktopHeldPhoneHero";

function BrandMark({ className = "h-8 w-8" }: { className?: string }) {
  return (
    <svg viewBox="0 0 40 40" className={className} aria-hidden="true" focusable="false">
      <circle cx="20" cy="20" r="14.5" fill="none" stroke="currentColor" strokeWidth="1.8" />
      <path
        d="M13.5 20h13M16.5 15.5h7M16.5 24.5h7"
        stroke="currentColor"
        strokeWidth="1.5"
        strokeLinecap="round"
        opacity="0.72"
      />
      <circle cx="27.2" cy="27.2" r="3.1" fill="#D47443" stroke="#171310" strokeWidth="1.4" />
    </svg>
  );
}

const repository = "https://github.com/UmarAlMukhtar/momento";
const previewVersion = "2.0.9";
const apk = `${repository}/releases/download/v${previewVersion}-preview.1/Memento-Android-${previewVersion}.apk`;
const base = import.meta.env.BASE_URL;

export function Landing() {
  return (
    <div className="relative min-h-screen overflow-hidden bg-paper text-ink">
      <div
        className="absolute inset-0 bg-cover bg-[center_42%] opacity-80"
        style={{ backgroundImage: `url("${base}images/wood-keys-hero.webp")` }}
        aria-hidden="true"
      />
      <div className="landing-scrim photo-scrim absolute inset-0" aria-hidden="true" />
      <div className="grain absolute inset-0" aria-hidden="true" />

      <header className="relative z-20 mx-auto flex max-w-[1440px] items-center justify-between gap-4 px-6 py-4 md:py-6 lg:px-10">
        <a href={base} aria-label="Memento home" className="flex min-h-11 items-center gap-3 rounded-full">
          <BrandMark className="h-9 w-9" />
          <span className="font-display text-[1.45rem] font-medium tracking-[-0.055em]">Memento</span>
        </a>
        <a href={repository} className="btn-secondary min-h-11 px-4">
          <svg viewBox="0 0 24 24" fill="currentColor" aria-hidden="true" className="h-[18px] w-[18px]">
            <path d="M12 2a10 10 0 0 0-3.16 19.49c.5.09.68-.22.68-.48v-1.86c-2.78.6-3.37-1.18-3.37-1.18-.45-1.16-1.11-1.47-1.11-1.47-.91-.62.07-.61.07-.61 1 .07 1.53 1.03 1.53 1.03.9 1.53 2.35 1.09 2.92.83.09-.65.35-1.09.64-1.34-2.22-.25-4.55-1.11-4.55-4.94 0-1.09.39-1.99 1.03-2.69-.1-.25-.45-1.27.1-2.65 0 0 .84-.27 2.75 1.03a9.57 9.57 0 0 1 5 0c1.91-1.3 2.75-1.03 2.75-1.03.55 1.38.2 2.4.1 2.65.64.7 1.03 1.6 1.03 2.69 0 3.84-2.34 4.69-4.57 4.94.36.31.68.92.68 1.85v2.74c0 .27.18.58.69.48A10 10 0 0 0 12 2Z" />
          </svg>
          GitHub
        </a>
      </header>

      <main className="relative z-10 mx-auto max-w-[1440px] px-6 lg:px-10">
        <section className="grid items-center gap-9 pb-8 pt-9 md:min-h-[calc(100svh-104px)] md:grid-cols-[1fr_0.95fr] md:gap-6 md:pb-14 md:pt-6 lg:gap-8">
          <div className="max-w-[38rem]">
            <h1 className="font-display text-[clamp(3rem,6.8vw,6.4rem)] font-medium leading-[0.9] tracking-[-0.075em] text-ink">
              Put it down.
              <span className="block text-ink-muted">Find it later.</span>
            </h1>
            <p className="mt-6 max-w-[28rem] text-[1.05rem] leading-relaxed text-ink-soft md:mt-8">
              Tell Nova where you left your keys. Ask later and see the last place you saved,
              right on your phone.
            </p>
            <a href={apk} className="btn-primary mt-6 gap-3 px-6 md:mt-8">
              Download APK
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true" className="h-4 w-4">
                <path d="M12 3v12m-4-4 4 4 4-4M4 16v4h16v-4" />
              </svg>
            </a>
            <p className="mt-4 text-xs text-ink-muted">Android 8.0+ · ARM64 · {previewVersion} preview</p>
          </div>

          <DesktopHeldPhoneHero />
        </section>
      </main>
    </div>
  );
}
