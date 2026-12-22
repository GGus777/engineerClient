package com.engineerclient.roomeditor

import com.engineerclient.dungeonpack.pack.rooms.RoomPack
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class RoomListViewTest {
    private fun room(name: String, tag: RoomTag?, shape: String = "1x1", secrets: Int = 0, routes: Int = 0, toFix: Boolean = false) =
        RoomListView.Room(name, name, tag, shape, secrets, routes, toFix)

    private val rooms = listOf(
        room("Water Board", RoomTag.PUZZLE), room("Museum", RoomTag.S2X2, "2x2", 5, 2), room("altar", RoomTag.L, "L", 6), room("Layers", RoomTag.S1X4, "1x4", 6, 1, toFix = true),
        room("Admin", RoomTag.S1X1), room("Trinity", RoomTag.RARE, "1x1", 4), room("Blood", RoomTag.BLOOD), room("Fairy", RoomTag.FAIRY),
    )

    private fun RoomListView.names() = sections(rooms).flatMap { it.rooms }
    private fun RoomListView.titles() = sections(rooms).map { it.title }

    @Test fun everyRoomOfTheGameHasATagAndASize() {
        val pack = assertNotNull(RoomPack.load(Path.of("src/resources/assets/engineerclient/dungeonpack/packs")))
        for (d in pack.designs) {
            assertNotNull(RoomTag.of(d.type, d.shape), "${d.name} ${d.type} ${d.shape}")
            assertEquals(true, d.shape in RoomListView.SIZES, "${d.name} ${d.shape}")
        }
    }

    @Test fun aCategorysTipLeavesItsSubTagsInSight() {
        assertNotNull(RoomListView().about(RoomCategory.ALWAYS))
        assertEquals(null, RoomListView().toggle(RoomCategory.ALWAYS).about(RoomCategory.ALWAYS))
    }

    @Test fun nameGoesBothWaysWithoutTitles() {
        val a = RoomListView()
        assertEquals(listOf("Admin", "altar", "Blood", "Fairy", "Layers", "Museum", "Trinity", "Water Board"), a.names())
        assertEquals(a.names().reversed(), a.copy(down = true).names())
        assertEquals(listOf<String?>(null), a.titles())
    }

    @Test fun sizeIsCutInTitledPartsInTheAskedOrder() {
        val v = RoomListView(RoomSort.SIZE)
        assertEquals(listOf<String?>("1x1 §8(5)", "1x4 §8(1)", "L §8(1)", "2x2 §8(1)"), v.titles())
        assertEquals(v.titles().reversed(), v.copy(down = true).titles())
        assertEquals("Admin", v.names().first())
    }

    @Test fun typeIsCutByCategoryAndKeepsNamesInOrder() {
        val v = RoomListView(RoomSort.TYPE)
        assertEquals(listOf<String?>("Classic §8(5)", "Puzzle §8(1)", "Always Present §8(2)"), v.titles())
        assertEquals(listOf("Blood", "Fairy"), v.copy(down = true).names().take(2))
    }

    @Test fun routesAndSecretsAreNotCut() {
        assertEquals(listOf("Museum", "Layers"), RoomListView(RoomSort.ROUTES, down = true).names().take(2))
        assertEquals(listOf("altar", "Layers", "Museum", "Trinity"), RoomListView(RoomSort.SECRETS, down = true).names().take(4))
        assertEquals(listOf<String?>(null), RoomListView(RoomSort.SECRETS).titles())
    }

    @Test fun filtersAddUp() {
        assertEquals(listOf("Layers", "Museum"), RoomListView(routes = RouteFilter.WITH).names())
        assertEquals(listOf("Layers"), RoomListView(routes = RouteFilter.WITH, toFix = true).names())
        assertEquals(emptyList(), RoomListView(tags = setOf(RoomTag.PUZZLE), routes = RouteFilter.WITH).names())
        assertEquals(6, RoomListView(routes = RouteFilter.WITHOUT).names().size)
    }

    @Test fun aSubTagNarrowsItsCategoryOnly() {
        val classic = RoomListView().toggle(RoomCategory.PUZZLE).toggle(RoomCategory.CLASSIC)
        assertEquals(6, classic.names().size)
        val one = classic.toggle(RoomTag.L)
        assertEquals(listOf("altar", "Water Board"), one.names())
        assertEquals(listOf("altar", "Museum", "Water Board"), one.toggle(RoomTag.S2X2).names())
        // none left: all of it again
        assertEquals(classic.tags, one.toggle(RoomTag.L).tags)
        assertEquals(setOf(RoomTag.PUZZLE), one.toggle(RoomCategory.CLASSIC).tags)
    }

    @Test fun itIsKeptAndOldOrBrokenSavesStillOpen() {
        val v = RoomListView(RoomSort.SIZE, true, setOf(RoomTag.L, RoomTag.FAIRY), RouteFilter.WITHOUT, true)
        assertEquals(v, RoomListView.read(v.save()))
        assertEquals(RoomListView(), RoomListView.read(RoomListView().save()))
        assertEquals(RoomListView(), RoomListView.read(""))
        assertEquals(RoomListView(tags = setOf(RoomTag.L)), RoomListView.read("OLD;up;GONE;;L,NOPE"))
        // the setting refuses a longer text
        assertEquals(true, RoomListView(RoomSort.SECRETS, true, RoomTag.entries.toSet(), RouteFilter.WITHOUT, true).save().length <= 256)
    }
}
