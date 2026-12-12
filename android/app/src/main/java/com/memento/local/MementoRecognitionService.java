package com.memento.local;

import android.content.Intent;
import android.os.Bundle;
import android.os.Process;
import android.os.RemoteException;
import android.speech.RecognitionService;
import android.speech.SpeechRecognizer;

import java.util.ArrayList;
import java.util.Collections;

/** Private speech backend for Memento's Android assistant registration. */
public final class MementoRecognitionService extends RecognitionService {
    private static final String OWNER = "assistant_recognition_service";
    private NativeVoiceController controller;
    private Callback active;
    private int generation;

    @Override
    protected void onStartListening(Intent recognizerIntent, Callback listener) {
        // The Android speech manager passes the originating UID, even though
        // it is the system process that binds to this exported service.
        if (listener.getCallingUid() != Process.myUid()) {
            reply(listener, cb -> cb.error(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS));
            return;
        }
        if (active != null) {
            reply(listener, cb -> cb.error(SpeechRecognizer.ERROR_RECOGNIZER_BUSY));
            return;
        }
        if (controller == null) controller = new NativeVoiceController(this);
        active = listener;
        generation = controller.startListening(OWNER, new NativeVoiceController.SessionListener() {
            public void onPreparing(int g, String detail) {}
            public void onListening(int g, String detail) {
                if (active == listener) reply(listener, cb -> cb.readyForSpeech(new Bundle()));
            }
            public void onAudioLevel(int g, float level) {
                if (active == listener) reply(listener, cb -> cb.rmsChanged(level));
            }
            public void onPartial(int g, String text) {
                if (active == listener) reply(listener, cb -> cb.partialResults(resultsOf(text)));
            }
            public void onProcessing(int g, String detail) {
                if (active == listener) reply(listener, Callback::endOfSpeech);
            }
            public void onResult(int g, String text, NativeVoiceController.TurnTiming timing) {
                finishListening(listener, cb -> cb.results(resultsOf(text)));
            }
            public void onError(int g, String code, String detail) {
                int error = "permission".equals(code)
                        ? SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS
                        : SpeechRecognizer.ERROR_NO_MATCH;
                finishListening(listener, cb -> cb.error(error));
            }
            public void onCancelled(int g, String detail) {
                finishListening(listener, cb -> cb.error(SpeechRecognizer.ERROR_CLIENT));
            }
        });
    }

    @Override
    protected void onStopListening(Callback listener) {
        if (active == listener) controller.stopListening(OWNER, generation);
    }

    @Override
    protected void onCancel(Callback listener) {
        if (active != listener) return;
        active = null;
        controller.cancelListening(OWNER, generation, false);
    }

    @Override
    public void onDestroy() {
        active = null;
        if (controller != null) controller.release();
        super.onDestroy();
    }

    private void finishListening(Callback listener, Response response) {
        if (active != listener) return;
        active = null;
        reply(listener, response);
    }

    private static Bundle resultsOf(String text) {
        Bundle bundle = new Bundle();
        bundle.putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION,
                new ArrayList<>(Collections.singletonList(text)));
        return bundle;
    }

    private interface Response {
        void send(Callback callback) throws RemoteException;
    }

    private static void reply(Callback listener, Response response) {
        try {
            response.send(listener);
        } catch (RemoteException ignored) {
            // Android has already disconnected the caller.
        }
    }
}
