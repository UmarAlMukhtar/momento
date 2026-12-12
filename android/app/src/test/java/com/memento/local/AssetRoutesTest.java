package com.memento.local;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class AssetRoutesTest {
    @Test
    public void normalizesTheSlashStrippedByAddPathHandler() {
        assertEquals("/app", AssetRoutes.normalize("app"));
        assertEquals("/app/library", AssetRoutes.normalize("app/library"));
        assertEquals("/", AssetRoutes.normalize(null));
    }

    @Test
    public void servesTheAppEntryInsteadOfALiteralAppAsset() {
        assertEquals("index.html", AssetRoutes.relativeAsset("app"));
        assertEquals("index.html", AssetRoutes.relativeAsset("/app"));
        assertEquals("index.html", AssetRoutes.relativeAsset("/app/"));
        assertEquals("index.html", AssetRoutes.relativeAsset("app/remember"));
        assertEquals("index.html", AssetRoutes.relativeAsset("/app/library/objects/abc"));
        assertEquals("index.html", AssetRoutes.relativeAsset(""));
    }

    @Test
    public void keepsRealAssetsAndNestedRoutesWorking() {
        assertEquals("assets/index.js", AssetRoutes.relativeAsset("assets/index.js"));
        assertEquals("images/wood-keys-hero.webp", AssetRoutes.relativeAsset("/images/wood-keys-hero.webp"));
        assertEquals("manus-routes.json", AssetRoutes.relativeAsset("app/manus-routes.json"));
        assertEquals("manus-routes.json", AssetRoutes.relativeAsset("manus-routes.json"));
    }

    @Test
    public void rejectsTraversalAndTheRemovedNetworkVoiceApi() {
        assertNull(AssetRoutes.relativeAsset("/app/../secret"));
        assertNull(AssetRoutes.relativeAsset("app\\secret"));
        assertNull(AssetRoutes.relativeAsset("/api/voice/status"));
        assertNull(AssetRoutes.relativeAsset("api/voice/transcribe"));
    }
}
