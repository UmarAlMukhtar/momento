package com.memento.local;

import java.util.Objects;
import java.util.function.Consumer;

/** Holds one early wake result in memory until the matching viewfinder claims it.
 * All methods and posted callbacks run on the same thread.
 */
final class WakeHandoff {
    private final Consumer<Runnable> post;
    private long lastToken;
    private Pending pending;

    WakeHandoff(Consumer<Runnable> post) {
        this.post = Objects.requireNonNull(post);
    }

    void begin(long token) {
        if (token <= lastToken) return;
        clear();
        lastToken = token;
        pending = new Pending(token);
    }

    boolean isPending(long token) {
        return pending != null && pending.token == token;
    }

    boolean claim(long token, Consumer<String> callback) {
        if (!isPending(token) || pending.callback != null || callback == null) return false;
        pending.callback = callback;
        postCompletionIfReady();
        return true;
    }

    void complete(long token, String utterance) {
        if (!isPending(token) || pending.utterance != null) return;
        if (utterance == null) {
            clear();
            return;
        }
        pending.utterance = utterance;
        postCompletionIfReady();
    }

    void cancel(long token) {
        if (isPending(token)) clear();
    }

    void clear() {
        if (pending == null) return;
        Consumer<String> callback = pending.callback;
        pending.callback = null;
        pending.utterance = null;
        pending = null;
        if (callback != null) post.accept(() -> callback.accept(null));
    }

    private void postCompletionIfReady() {
        Pending ready = pending;
        if (ready.callback == null || ready.utterance == null) return;
        post.accept(() -> {
            if (pending != ready) return;
            Consumer<String> callback = ready.callback;
            String utterance = ready.utterance;
            ready.callback = null;
            ready.utterance = null;
            pending = null;
            callback.accept(utterance);
        });
    }

    private static final class Pending {
        final long token;
        Consumer<String> callback;
        String utterance;

        Pending(long token) {
            this.token = token;
        }
    }
}
