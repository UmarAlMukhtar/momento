import type { AndroidVoiceBridge, AndroidVoiceEvent } from "../lib/voice";

declare global {
  interface Window {
    MementoVoice?: AndroidVoiceBridge;
    __mementoAndroidVoice?: (event: AndroidVoiceEvent) => void;
    __mementoHandleBack?: () => boolean;
  }
}

export {};
