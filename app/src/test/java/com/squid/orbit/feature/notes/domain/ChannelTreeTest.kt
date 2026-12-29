package com.squid.orbit.feature.notes.domain

import com.squid.orbit.feature.notes.data.ChannelKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The hierarchy, and the rule that keeps it a hierarchy.
 *
 * The cycle test is the one that matters most in this module. A tree that has
 * become a ring does not crash and does not look broken — it simply detaches a
 * branch from every root, and every note under it is still in the database and
 * permanently unreachable. There is no error message for that, so there has to be
 * a test.
 */
class ChannelTreeTest {

    private val channels = Tree.sample()

    @Test
    fun `legacy branches move into folders while content-only children reject moves`() {
        val legacy = Tree.channel(1, "Legacy")
        val child = Tree.channel(2, "Child", parent = 1)
        val folder = Tree.channel(3, "Folder").copy(kind = ChannelKind.Folder)
        val note = Tree.channel(4, "Notes").copy(kind = ChannelKind.Note)
        val mixed = listOf(legacy, child, folder, note)

        assertEquals(MoveCheck.Allowed, canMove(mixed, legacy.id, folder.id))
        assertEquals(MoveCheck.Incompatible, canMove(mixed, child.id, note.id))
        assertEquals(MoveCheck.IntoOwnDescendant, canMove(mixed, legacy.id, child.id))
        assertFalse(validMoveTargets(mixed, child.id).contains(note))
        assertFalse(legacy.isFolder)
        assertTrue(legacy.canContainChildren)
    }

    // ------------------------------------------------------------ structure

    @Test
    fun `roots are the channels with no parent`() {
        val forest = channelForest(channels)
        assertEquals(listOf("Work", "Personal"), forest.map { it.channel.name })
    }

    @Test
    fun `nesting is real and goes as deep as the data does`() {
        val work = channelForest(channels).first()
        val projects = work.children.first()

        assertEquals("Projects", projects.channel.name)
        assertEquals(1, projects.depth)
        assertEquals(listOf("NAS", "AGAMOB"), projects.children.map { it.channel.name })
        assertEquals(2, projects.children.first().depth)
    }

    @Test
    fun `manual order wins over the name`() {
        val reordered = listOf(
            Tree.channel(1, "Alpha", sortOrder = 2),
            Tree.channel(2, "Beta", sortOrder = 0),
            Tree.channel(3, "Gamma", sortOrder = 1),
        )
        assertEquals(
            listOf("Beta", "Gamma", "Alpha"),
            channelForest(reordered).map { it.channel.name },
        )
    }

    @Test
    fun `two channels on the same position fall back to the name`() {
        // Without a tiebreak, two freshly created siblings would swap places on
        // every redraw depending on which row the query happened to return first.
        val tied = listOf(
            Tree.channel(1, "Zebra", sortOrder = 0),
            Tree.channel(2, "Apple", sortOrder = 0),
        )
        assertEquals(
            listOf("Apple", "Zebra"),
            channelForest(tied).map { it.channel.name },
        )
    }

    @Test
    fun `a channel may hold notes and children at the same time`() {
        // Legacy channels retain both capabilities.

        val projects = channelForest(channels).first().children.first()
        assertTrue(projects.hasChildren)
        assertEquals(2L, projects.id)
    }

    @Test
    fun `a channel whose parent vanished is shown at the top rather than lost`() {
        val orphaned = listOf(
            Tree.channel(1, "Work"),
            Tree.channel(9, "Stranded", parent = 404),
        )
        val roots = channelForest(orphaned)

        assertEquals(
            "hiding somebody's notes is worse than showing them at the top",
            setOf("Work", "Stranded"),
            roots.map { it.channel.name }.toSet(),
        )
        assertTrue(roots.all { it.depth == 0 })
    }

    @Test
    fun `a channel claiming itself as parent does not hang the tree`() {
        val selfParent = listOf(Tree.channel(1, "Loop", parent = 1))
        assertEquals(1, channelForest(selfParent).size)
    }

    @Test
    fun `a two-channel ring terminates instead of recursing forever`() {
        // Not reachable through canMove — this is the guard behind the guard.
        val ring = listOf(
            Tree.channel(1, "A", parent = 2),
            Tree.channel(2, "B", parent = 1),
        )
        assertTrue(channelForest(ring).size <= 2)
    }

    // -------------------------------------------------------------- visible

    @Test
    fun `everything is listed when nothing is collapsed`() {
        assertEquals(channels.size, visibleChannels(channels).size)
    }

    @Test
    fun `collapsing hides descendants but keeps the channel itself`() {
        val collapsed = channels.map {
            if (it.id == 2L) it.copy(expanded = false) else it
        }
        val names = visibleChannels(collapsed).map { it.channel.name }

        assertTrue("the collapsed channel is still there", names.contains("Projects"))
        assertFalse(names.contains("NAS"))
        assertFalse(names.contains("AGAMOB"))
        assertTrue("an unrelated branch is untouched", names.contains("Random"))
    }

    @Test
    fun `collapsing a root folds its whole branch`() {
        val collapsed = channels.map {
            if (it.id == 1L) it.copy(expanded = false) else it
        }
        assertEquals(
            listOf("Work", "Personal", "Random"),
            visibleChannels(collapsed).map { it.channel.name },
        )
    }

    @Test
    fun `indentation stops growing but depth does not`() {
        val deep = (1..8L).map { level ->
            Tree.channel(level, "level$level", parent = if (level == 1L) null else level - 1)
        }
        val rows = visibleChannels(deep)

        assertEquals("depth is still the truth", 7, rows.last().depth)
        assertEquals("but the drawing stops widening", MaxIndentDepth, rows.last().indent)
    }

    @Test
    fun `hasChildren marks exactly the parents`() {
        val rows = visibleChannels(channels).associateBy { it.channel.name }
        assertTrue(rows.getValue("Projects").hasChildren)
        assertFalse(rows.getValue("NAS").hasChildren)
    }

    // ---------------------------------------------------------- descendants

    @Test
    fun `descendants reach every level below`() {
        assertEquals(setOf(2L, 3L, 4L, 5L), descendantIdsOf(channels, 1L))
        assertEquals(setOf(3L, 4L), descendantIdsOf(channels, 2L))
        assertTrue(descendantIdsOf(channels, 3L).isEmpty())
    }

    @Test
    fun `a branch is ordered deepest first so a delete never orphans a row`() {
        val branch = branchIdsDeepestFirst(channels, 1L)
        assertEquals(setOf(1L, 2L, 3L, 4L, 5L), branch.toSet())
        assertTrue(
            "the root is removed last",
            branch.last() == 1L,
        )
        assertTrue(
            "a child comes before its parent",
            branch.indexOf(3L) < branch.indexOf(2L),
        )
    }

    // ---------------------------------------------------- the cycle rule

    @Test
    fun `an ordinary move is allowed`() {
        // Meetings(5) into Projects(2): unrelated branches.
        assertEquals(MoveCheck.Allowed, canMove(channels, movingId = 5L, newParentId = 2L))
    }

    @Test
    fun `moving to the top level is always allowed`() {
        assertEquals(MoveCheck.Allowed, canMove(channels, movingId = 3L, newParentId = null))
    }

    @Test
    fun `a channel cannot be moved inside itself`() {
        assertEquals(MoveCheck.IntoItself, canMove(channels, movingId = 2L, newParentId = 2L))
    }

    @Test
    fun `a channel cannot be moved inside its own child`() {
        // Projects(2) into NAS(3) would detach Work's whole branch.
        assertEquals(
            MoveCheck.IntoOwnDescendant,
            canMove(channels, movingId = 2L, newParentId = 3L),
        )
    }

    @Test
    fun `a channel cannot be moved inside a deeper descendant either`() {
        // Work(1) into NAS(3), two levels down. The naive "is it my child" check
        // would wave this through.
        assertEquals(
            MoveCheck.IntoOwnDescendant,
            canMove(channels, movingId = 1L, newParentId = 3L),
        )
    }

    @Test
    fun `a move that changes nothing is reported rather than written`() {
        assertEquals(MoveCheck.AlreadyThere, canMove(channels, movingId = 3L, newParentId = 2L))
        assertEquals(MoveCheck.AlreadyThere, canMove(channels, movingId = 1L, newParentId = null))
    }

    @Test
    fun `a move involving a channel that no longer exists is refused`() {
        assertEquals(MoveCheck.Missing, canMove(channels, movingId = 404L, newParentId = 1L))
        assertEquals(MoveCheck.Missing, canMove(channels, movingId = 1L, newParentId = 404L))
    }

    @Test
    fun `the move picker never offers an illegal target`() {
        val targets = validMoveTargets(channels, movingId = 2L).map { it.id }
        assertFalse("itself", targets.contains(2L))
        assertFalse("its child", targets.contains(3L))
        assertFalse("its other child", targets.contains(4L))
        assertTrue("an unrelated branch", targets.contains(6L))
        assertTrue("its own parent, which is a real move", targets.contains(1L))
    }

    @Test
    fun `every target the picker offers passes the check`() {
        for (moving in channels) {
            for (target in validMoveTargets(channels, moving.id)) {
                val verdict = canMove(channels, moving.id, target.id)
                assertTrue(
                    "offered ${target.name} for ${moving.name} but got $verdict",
                    verdict == MoveCheck.Allowed || verdict == MoveCheck.AlreadyThere,
                )
            }
        }
    }

    // --------------------------------------------------------------- paths

    @Test
    fun `a path runs from the root down to the channel`() {
        assertEquals(
            listOf("Work", "Projects", "NAS"),
            channelPath(channels, 3L).map { it.name },
        )
        assertEquals("Work / Projects / NAS", channelPathLabel(channels, 3L))
    }

    @Test
    fun `a root's path is just itself, and an unknown id has none`() {
        assertEquals(listOf("Work"), channelPath(channels, 1L).map { it.name })
        assertTrue(channelPath(channels, 404L).isEmpty())
        assertTrue(channelPath(channels, null).isEmpty())
    }

    @Test
    fun `children are the direct ones only`() {
        assertEquals(listOf("Projects", "Meetings"), childrenOf(channels, 1L).map { it.name })
        assertEquals(listOf("Work", "Personal"), childrenOf(channels, null).map { it.name })
    }

    // ---------------------------------------------------------------- names

    @Test
    fun `a name is trimmed and spaces become hyphens`() {
        assertEquals("incident-response", normaliseChannelName("  incident response  "))
        assertEquals("iso-27001", normaliseChannelName("iso   27001"))
    }

    @Test
    fun `a name keeps its own characters rather than being forced to ASCII`() {
        // This is somebody's filing system, not a URL.
        assertEquals("café-notes", normaliseChannelName("café notes"))
    }

    @Test
    fun `blank is not a name`() {
        assertFalse(isValidChannelName("   "))
        assertFalse(isValidChannelName(""))
        assertTrue(isValidChannelName("nas"))
    }
}

