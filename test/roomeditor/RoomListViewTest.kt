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

    private val classic = RoomListView().only(RoomCategory.CLASSIC)

    @Test fun aCategorysTipLeavesItsSubTagsInSight() {
        assertEquals(null, RoomListView().about(RoomCategory.ALWAYS))
        assertNotNull(RoomListView().toggle(RoomCategory.ALWAYS).about(RoomCategory.ALWAYS))
    }

    @Test fun nameGoesBothWaysWithoutTitlesInOneCategory() {
        assertEquals(listOf("Admin", "altar", "Layers", "Museum", "Trinity"), classic.names())
        assertEquals(classic.names().reversed(), classic.copy(down = true).names())
        assertEquals(listOf<String?>(null), classic.titles())
    }

    @Test fun twoCategoriesAreCutByTypeWhateverTheOrder() {
        val types = listOf<String?>("Classic §8(5)", "Puzzle §8(1)", "Always Present §8(2)")
        for (s in RoomSort.entries) assertEquals(types, RoomListView(s).titles(), s.name)
        assertEquals(types.reversed(), RoomListView(RoomSort.TYPE, down = true).titles())
        assertEquals(types, RoomListView(down = true).titles())
        // the order goes inside each part
        assertEquals(listOf("Trinity", "Museum", "Layers", "altar", "Admin", "Water Board", "Fairy", "Blood"), RoomListView(down = true).names())
        assertEquals(listOf("Museum", "altar", "Layers"), RoomListView(RoomSort.SIZE, down = true).names().take(3))
        assertEquals(listOf<String?>("Classic §8(5)", "Always Present §8(2)"), RoomListView().toggle(RoomCategory.PUZZLE).titles())
    }

    @Test fun sizeIsCutInTitledPartsInOneCategory() {
        val v = classic.copy(sort = RoomSort.SIZE)
        assertEquals(listOf<String?>("1x1 §8(2)", "1x4 §8(1)", "L §8(1)", "2x2 §8(1)"), v.titles())
        assertEquals(v.titles().reversed(), v.copy(down = true).titles())
        assertEquals("Admin", v.names().first())
    }

    @Test fun routesAndSecretsAreNotCutInOneCategory() {
        assertEquals(listOf("Museum", "Layers"), classic.copy(sort = RoomSort.ROUTES, down = true).names().take(2))
        assertEquals(listOf("altar", "Layers", "Museum", "Trinity"), classic.copy(sort = RoomSort.SECRETS, down = true).names().take(4))
        assertEquals(listOf<String?>(null), classic.copy(sort = RoomSort.SECRETS).titles())
    }

    @Test fun aFoldedPartIsItsTitleAlone() {
        val title = partHeight(11, titled = true, folded = true, cols = 5)
        assertEquals(title, partHeight(140, titled = true, folded = true, cols = 5))
        // 11 rooms by 5 = 3 rows
        val rows = partHeight(11, titled = false, folded = false, cols = 5)
        assertEquals(3 * partHeight(1, titled = false, folded = false, cols = 5), rows)
        assertEquals(true, partHeight(11, titled = true, folded = false, cols = 5) > title + rows)
    }

    @Test fun aSearchFindsARoomWhateverIsPickedOrFolded() {
        val v = RoomListView(RoomSort.SIZE, true, setOf(RoomTag.PUZZLE), RouteFilter.WITHOUT, true, setOf("Classic"))
        assertEquals(emptyList(), v.sections(rooms))
        assertEquals(listOf("Museum"), v.find(rooms, " muse ").flatMap { it.rooms })
        assertEquals(emptySet(), v.looking("muse").closed)
        // the filters are back once the search is empty
        assertEquals(v, v.looking(" "))
        assertEquals(emptyList(), v.find(rooms, ""))
    }

    @Test fun filtersAddUp() {
        assertEquals(listOf("Layers", "Museum"), RoomListView(routes = RouteFilter.WITH).names())
        assertEquals(listOf("Layers"), RoomListView(routes = RouteFilter.WITH, toFix = true).names())
        assertEquals(emptyList(), RoomListView(tags = setOf(RoomTag.PUZZLE), routes = RouteFilter.WITH).names())
        assertEquals(6, RoomListView(routes = RouteFilter.WITHOUT).names().size)
    }

    @Test fun leftClickTakesOutAndPutsBack() {
        val all = RoomListView()
        assertEquals(false, "Museum" in all.toggle(RoomTag.S2X2).names())
        assertEquals(all, all.toggle(RoomTag.S2X2).toggle(RoomTag.S2X2))
        assertEquals(listOf("Water Board", "Blood", "Fairy"), all.toggle(RoomCategory.CLASSIC).names())
        assertEquals(all, all.toggle(RoomCategory.CLASSIC).toggle(RoomCategory.CLASSIC))
        // the last one out: everything again
        assertEquals(all, all.only(RoomTag.L).toggle(RoomTag.L))
        assertEquals(all, classic.toggle(RoomCategory.CLASSIC))
    }

    @Test fun rightClickLeavesOnlyItThenEverythingAgain() {
        assertEquals(listOf("altar"), RoomListView().only(RoomTag.L).names())
        assertEquals(RoomListView(), RoomListView().only(RoomTag.L).only(RoomTag.L))
        assertEquals(setOf(RoomTag.PUZZLE), classic.only(RoomCategory.PUZZLE).tags)
        assertEquals(RoomListView(), classic.only(RoomCategory.CLASSIC))
    }

    @Test fun aPartFoldsAndOpensWithoutLosingItsRooms() {
        val v = RoomListView().fold("Classic")
        assertEquals(setOf("Classic"), v.closed)
        assertEquals(RoomListView().names(), v.names())
        assertEquals("Classic", v.sections(rooms).first().key)
        assertEquals(v, RoomListView.read(v.save()))
        assertEquals(RoomListView(), v.fold("Classic"))
    }

    @Test fun itIsKeptAndOldOrBrokenSavesStillOpen() {
        val v = RoomListView(RoomSort.SIZE, true, setOf(RoomTag.L, RoomTag.FAIRY), RouteFilter.WITHOUT, true)
        assertEquals(v, RoomListView.read(v.save()))
        assertEquals(RoomListView(), RoomListView.read(RoomListView().save()))
        assertEquals(RoomListView(), RoomListView.read(""))
        assertEquals(RoomListView(tags = setOf(RoomTag.L)), RoomListView.read("OLD;up;GONE;;L,NOPE"))
        // the setting refuses a longer text
        assertEquals(true, RoomListView(RoomSort.SECRETS, true, RoomTag.entries.drop(1).toSet(), RouteFilter.WITHOUT, true, RoomCategory.entries.map { it.label }.toSet() + RoomListView.SIZES + "Other").save().length <= 256)
    }
}
