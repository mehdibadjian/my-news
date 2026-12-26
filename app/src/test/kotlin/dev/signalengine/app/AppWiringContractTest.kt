package dev.signalengine.app

import dev.signalengine.app.ui.ExportScope
import dev.signalengine.core.model.DefaultModelCatalog
import dev.signalengine.core.model.ModelRole
import dev.signalengine.core.model.StarterFeedManifest
import dev.signalengine.feature.widget.WidgetSyncContract
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppWiringContractTest {

    @Test
    fun `shortcut and widget action constants match manifest contract`() {
        assertEquals("dev.signalengine.ACTION_SHORTCUT_SYNC", MainActivity.ACTION_SHORTCUT_SYNC)
        assertEquals("dev.signalengine.ACTION_SHORTCUT_RAG", MainActivity.ACTION_SHORTCUT_RAG)
        assertEquals("dev.signalengine.ACTION_TRIGGER_DELTA_SYNC", WidgetSyncContract.ACTION_TRIGGER_DELTA_SYNC)
    }

    @Test
    fun `export scopes and model catalog cover expected defaults`() {
        assertEquals(
            listOf(ExportScope.ALL_24H, ExportScope.TOP_10, ExportScope.CATEGORY),
            ExportScope.entries,
        )
        assertEquals(6, DefaultModelCatalog.models.size)
        assertTrue(DefaultModelCatalog.defaultForRole(ModelRole.PRIMARY_SLM) != null)
        assertTrue(DefaultModelCatalog.defaultForRole(ModelRole.EMBEDDING) != null)
        assertTrue(StarterFeedManifest.sources.isNotEmpty())
    }
}
