package com.memento.local;

import android.os.Bundle;
import android.service.voice.VoiceInteractionSession;
import android.service.voice.VoiceInteractionSessionService;

/** Public Android VoiceInteractionSessionService for Memento's Assistant role. */
public final class MementoVoiceInteractionSessionService extends VoiceInteractionSessionService {
    @Override
    public VoiceInteractionSession onNewSession(Bundle args) {
        return new MementoVoiceInteractionSession(this);
    }
}
