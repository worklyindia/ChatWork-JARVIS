package com.worklyindia.aivoice

import org.junit.Assert.*
import org.junit.Test

class JarvisPlannerResponseParserTest {
    @Test fun parsesPlainActionObject() {
        val result = JarvisPlannerResponseParser.parse("""{"done":false,"skill":"linux.exec","input":{"args":["python3","--version"]}}""")
        assertEquals("linux.exec", result.getString("skill"))
        assertEquals("python3", result.getJSONObject("input").getJSONArray("args").getString(0))
    }

    @Test fun parsesMarkdownFenceAndLeadingProviderText() {
        val result = JarvisPlannerResponseParser.parse("Here is the next step:\n\u0060\u0060\u0060json\n{\"done\":false,\"skill\":\"linux.review_file\",\"input\":{\"path\":\"main.py\"}}\n\u0060\u0060\u0060")
        assertEquals("linux.review_file", result.getString("skill"))
    }

    @Test fun bracesInsideEscapedJsonStringsDoNotEndObjectEarly() {
        val result = JarvisPlannerResponseParser.parse("""{"done":false,"skill":"linux.write_file","input":{"path":"a.json","content":"brace } and quote \" ok"}}""")
        assertEquals("linux.write_file", result.getString("skill"))
        assertTrue(result.getJSONObject("input").getString("content").contains("}"))
    }

    @Test fun acceptsDoneOnlyWhenBoolean() {
        assertTrue(JarvisPlannerResponseParser.parse("""{"done":true}""").getBoolean("done"))
        assertThrows(IllegalArgumentException::class.java) {
            JarvisPlannerResponseParser.parse("""{"done":"true"}""")
        }
    }

    @Test fun rejectsPlainTextAndWrongActionShape() {
        assertThrows(IllegalArgumentException::class.java) {
            JarvisPlannerResponseParser.parse("I will now create the file.")
        }
        assertThrows(IllegalArgumentException::class.java) {
            JarvisPlannerResponseParser.parse("""{"skill":"linux.exec","input":"not-an-object"}""")
        }
    }
}
