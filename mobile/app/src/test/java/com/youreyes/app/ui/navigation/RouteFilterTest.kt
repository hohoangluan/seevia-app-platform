package com.youreyes.app.ui.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RouteFilterTest {

    @Test
    fun accepts_the_routes_notifications_use() {
        assertEquals("auth", RouteFilter.accept("auth"))
        assertEquals("care", RouteFilter.accept("care"))
    }

    @Test
    fun drops_chat_links_from_old_notifications() {
        assertNull(RouteFilter.accept("chat/user-A1B2C3"))
        assertNull(RouteFilter.accept("chat/user_9?name=Me&toRelative=true"))
    }

    @Test
    fun drops_everything_else() {
        listOf(
            null, "", "home", "dev-test", "glasses", "chat", "chat/", "chat//x", "chat/a/b",
            "chat/has space", "chat/../auth", "chat/x?y=1", "chat/${"a".repeat(65)}",
            "chat/id?name=<script>", "auth?x=1", "AUTH", "https://evil", " auth",
        ).forEach { assertNull("should drop: $it", RouteFilter.accept(it)) }
    }
}
