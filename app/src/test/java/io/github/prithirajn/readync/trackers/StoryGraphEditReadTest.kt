package io.github.prithirajn.readync.trackers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class StoryGraphEditReadTest {
    private val book = """<a href="/edit-read-instance-from-book?book_id=6f2d&amp;read_instance_id=895870328">Edit</a>
        <a href="/read_instances/new?book_id=6f2d">Add a reread</a>
        <a href="/edit-read-instance-from-book?book_id=6f2d&amp;read_instance_id=701">Edit</a>"""

    private fun sel(name: String, chosen: String, max: Int) =
        "<select id=\"x\" name=\"read_instance[$name]\"><option value=\"\">-</option>" +
            (1..max).joinToString("") { "<option value=\"$it\"" + (if (it.toString() == chosen) " selected=\"selected\"" else "") + ">$it</option>" } + "</select>"

    private val stream = """<turbo-stream action="update" targets=".edit-read"><template>
        <form class="edit_read_instance" id="edit_read_instance_895870328" action="/read_instances/895870328" accept-charset="UTF-8" method="post">
        <input type="hidden" name="_method" value="patch" autocomplete="off" /><input type="hidden" name="authenticity_token" value="tok" autocomplete="off" />
        ${sel("start_day", "26", 31)}${sel("start_month", "9", 12)}<select name="read_instance[start_year]"><option value="2026" selected="selected">2026</option><option value="2025">2025</option></select>
        ${sel("day", "14", 31)}${sel("month", "11", 12)}<select name="read_instance[year]"><option value="2026" selected="selected">2026</option></select>
        <input type="hidden" name="book_id" value="6f2d" /><input type="hidden" name="read_instance_id" value="895870328" />
        <input type="submit" name="commit" value="Update" data-disable-with="Update" /></form></template></turbo-stream>"""

    @Test fun newestEditLink() {
        assertEquals("/edit-read-instance-from-book?book_id=6f2d&read_instance_id=895870328", StoryGraphTracker.editReadPath(book))
    }

    @Test fun fillsTheEditForm() {
        val f = assertNotNullAnd(StoryGraphTracker.DateForm.parse(stream))
        assertEquals("/read_instances/895870328", f.action)
        val out = f.fill(java.time.LocalDate.of(2026, 9, 20), java.time.LocalDate.of(2026, 12, 3))!!
        assertEquals("patch", out["_method"])
        assertEquals("20", out["read_instance[start_day]"]); assertEquals("9", out["read_instance[start_month]"]); assertEquals("2026", out["read_instance[start_year]"])
        assertEquals("3", out["read_instance[day]"]); assertEquals("12", out["read_instance[month]"]); assertEquals("2026", out["read_instance[year]"])
        assertEquals("895870328", out["read_instance_id"])
    }

    private fun <T> assertNotNullAnd(x: T?): T { assertNotNull(x); return x!! }
}
