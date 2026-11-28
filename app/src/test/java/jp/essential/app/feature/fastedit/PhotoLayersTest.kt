package jp.essential.app.feature.fastedit

import org.junit.Assert.*
import org.junit.Test

class PhotoLayersTest {
    @Test fun multiLayerMoveKeepsSelectedOrderAgainstEdgesAndLockedSiblings() {
        val keys = listOf("a", "b", "c", "d").map { "text:$it" }
        val document = PhotoDocument(texts = listOf("a", "b", "c", "d").map { PhotoText(it, id = it) })
        val top = keys.takeLast(2).toSet()
        val bottom = keys.take(2).toSet()

        assertSame(document, document.moveLayers(top, 1))
        assertSame(document, document.moveLayers(bottom, -1))
        val forward = document.moveLayers(bottom, 1)
        assertEquals(listOf(keys[2], keys[0], keys[1], keys[3]), forward.layers().map { it.key })
        assertEquals(keys, forward.moveLayers(bottom, -1).layers().map { it.key })
        assertEquals(listOf(keys[2], keys[3], keys[0], keys[1]),
            document.moveLayers(bottom, Int.MAX_VALUE).layers().map { it.key })
        val locked = document.setLayerLocked(keys[2], true)
        assertSame(locked, locked.moveLayers(bottom, 1))
    }

    @Test fun multiLayerMoveDoesNotChangeParentGroups() {
        val group = PhotoLayerGroup(id = "group")
        val parent = "group:${group.id}"
        val child = "text:child"
        val document = PhotoDocument(
            texts = listOf(PhotoText("子", id = "child"), PhotoText("外", id = "outside")),
            groups = listOf(group),
            parentGroups = mapOf(child to parent),
        )
        val moved = document.moveLayers(setOf(parent, child), -1)
        assertEquals(document.parentGroups, moved.parentGroups)
        assertEquals(listOf(child), moved.childrenOf(parent).map { it.key })
    }

    @Test fun legacyOrderAndStaleReferencesResolveWithoutDroppingLayers() {
        val stroke=PhotoStroke(listOf(PhotoPoint(.5f,.5f)),.1f,-1,id="stroke")
        val text=PhotoText("見出し",id="text")
        val document=PhotoDocument(strokes=listOf(stroke),texts=listOf(text))
        assertEquals(listOf("stroke:stroke","text:text"),document.layers().map { it.key })
        val ordered=document.copy(layerOrder=listOf("missing","text:text","text:text"))
        assertEquals(listOf("text:text","stroke:stroke"),ordered.layers().map { it.key })
        val added=ordered.appendText(PhotoText("追加",id="next"))
        assertEquals("text:next",added.layers().last().key)
    }
    @Test fun mixedLayerOperationsPreserveIdsAndPayload() {
        val stroke=PhotoStroke(listOf(PhotoPoint(.2f,.3f)),.1f,-1,id="stroke")
        val text=PhotoText("見出し",id="text",rotation=30f,font="serif")
        val initial=PhotoDocument(strokes=listOf(stroke),texts=listOf(text))
        val moved=initial.moveLayer("text:text",-1)
        assertEquals("text:text",moved.layers().first().key)
        val original=moved.layers().first()
        val duplicated=moved.duplicateLayer(original)
        assertEquals(3,duplicated.layers().size)
        assertNotEquals(duplicated.texts[0].id,duplicated.texts[1].id)
        assertEquals(text.copy(id=duplicated.texts[1].id),duplicated.texts[1])
        val styled=duplicated.styleLayer(original,visible=false,opacity=.3f,blend=PhotoBlendMode.Screen)
        assertFalse(styled.texts.first().visible)
        assertEquals(.3f,styled.texts.first().opacity,0f)
        assertEquals(stroke,styled.strokes.single())
        assertEquals(2,styled.removeLayer(original).layers().size)
        assertEquals(2,initial.layers().size)
    }
    @Test fun nonFiniteLayerGeometryIsRejected() {
        assertThrows(IllegalArgumentException::class.java) { PhotoPoint(Float.NaN,0f) }
        assertThrows(IllegalArgumentException::class.java) { PhotoText("文字",opacity=2f) }
        assertThrows(IllegalArgumentException::class.java) { PhotoStroke(emptyList(),Float.POSITIVE_INFINITY,-1) }
    }

    @Test fun colorFillCapturesTheConfirmedSelectionAndRejectsInvalidFillStrokes() {
        val selection=PhotoLayerMask(PhotoRegion(.1f,.2f,.6f,.8f),feather=.03f,density=.7f)
        val original=PhotoDocument(selectionMask=selection)
        val filled=original.appendSelectedColorFill(0x8044CCAA.toInt())
        val stroke=filled.strokes.single()

        assertTrue(stroke.colorFill)
        assertEquals(0x8044CCAA.toInt(),stroke.color)
        assertEquals(0f,stroke.width,0f)
        assertTrue(stroke.points.isEmpty())
        assertEquals(selection,filled.layerMasks["stroke:${stroke.id}"])
        assertNull(filled.applyPhotoSelection(PhotoSelectionCommand.Clear).selectionMask)
        assertEquals(selection,filled.applyPhotoSelection(PhotoSelectionCommand.Clear).layerMasks["stroke:${stroke.id}"])
        assertThrows(IllegalArgumentException::class.java) { PhotoDocument().appendSelectedColorFill(-1) }
        assertThrows(IllegalArgumentException::class.java) {
            PhotoStroke(listOf(PhotoPoint(.5f,.5f)),.1f,-1,colorFill=true)
        }
    }

    @Test fun layerLockBlocksEditsAndFlowsThroughGroups() {
        val text=PhotoText("固定",id="text")
        val stroke=PhotoStroke(listOf(PhotoPoint(.2f,.3f)),.1f,-1,id="stroke")
        val adjustment=PhotoAdjustmentLayer(id="adjustment")
        val inner=PhotoLayerGroup(id="inner")
        val outer=PhotoLayerGroup(id="outer")
        val document=PhotoDocument(strokes=listOf(stroke),texts=listOf(text),adjustmentLayers=listOf(adjustment),
            groups=listOf(inner,outer),parentGroups=mapOf("group:inner" to "group:outer","text:text" to "group:inner",
                "stroke:stroke" to "group:outer","adjustment:adjustment" to "group:outer"))
        val locked=document.setLayerLocked("group:outer",true)

        assertTrue(locked.isLayerLocked("group:outer"))
        assertTrue(locked.isLayerLocked("group:inner"))
        assertTrue(locked.isLayerLocked("text:text"))
        assertEquals(locked,locked.updateLayer(PhotoLayer.Text(text.copy(text="変更"))))
        assertEquals(locked,locked.setLayerMask("text:text",PhotoLayerMask()))
        assertEquals(locked,locked.setLayerVisibility("text:text",false))
        assertEquals(locked,locked.moveLayer("text:text",1))
        assertEquals(locked,locked.removeLayer(PhotoLayer.Group(inner)))
        assertEquals(locked,locked.duplicateLayer(PhotoLayer.Group(outer)))
        assertFalse(locked.canGroupLayers(setOf("stroke:stroke","adjustment:adjustment")))
        assertFalse(locked.canUngroupLayer("group:inner"))
        assertFalse(locked.canMoveLayerToGroup("text:text",null))

        val editable=document.setLayerLocked("text:text",true)
        assertFalse(editable.canDuplicate(PhotoLayer.Text(text)))
        assertTrue(editable.setLayerVisibility("text:text",false).texts.single().visible.not())
        val unlocked=editable.setLayerLocked("text:text",false)
        assertEquals("変更",unlocked.updateLayer(PhotoLayer.Text(text.copy(text="変更"))).texts.single().text)
    }
}
