package com.streamflixreborn.streamflix.kids

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChannelMembershipTest {
    @Test fun secondaryMovieMembershipDoesNotLeakIntoShowShelves() {
        val movie = Shelf("Universal", true, "", emptySet())
        val pbs = Shelf("PBS KIDS", true, "", emptySet())
        val special = KidTitle(1, "Special", null, movie, "2013-10-28", channels = listOf("PBS KIDS"))
        assertTrue(special.belongsTo(movie))
        assertTrue(special.belongsTo(pbs))
        assertFalse(special.belongsTo(pbs.copy(movie = false)))
    }
}
