package com.aaqib.baton

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ValidatorTest {

    private val longSpecBody =
        "Implement Validator.kt with deterministic checks for envelope markers, RE turn matching, TYPE header, secret redaction, curly quote detection, and SHA-256 dedupe. Ensure all 15 unit tests pass in CI before wiring into AccessibilityService."

    @Test
    fun `01 valid envelope with matching RE returns Forward`() {
        val input = """
            [[TO_PEER]]
            RE: 3
            TYPE: SPEC
            $longSpecBody
            [[/TO_PEER]]
        """.trimIndent()

        val res = Validator.validate(input, ValidationContext(expectedRe = 3))
        assertTrue(res is ValidationResult.Forward)
        val fwd = res as ValidationResult.Forward
        assertEquals(MessageType.SPEC, fwd.type)
        assertEquals(longSpecBody, fwd.payload)
    }

    @Test
    fun `02 mismatched RE returns Stop STALE_OR_WRONG_BUBBLE`() {
        val input = """
            [[TO_PEER]]
            RE: 2
            TYPE: SPEC
            $longSpecBody
            [[/TO_PEER]]
        """.trimIndent()

        val res = Validator.validate(input, ValidationContext(expectedRe = 3))
        assertEquals(ValidationResult.Stop("STALE_OR_WRONG_BUBBLE"), res)
    }

    @Test
    fun `03 no envelope and 19 chars returns FormatError`() {
        val res = Validator.validate("1234567890123456789", ValidationContext(expectedRe = 1))
        assertTrue(res is ValidationResult.FormatError)
    }

    @Test
    fun `04 open marker without close marker returns FormatError`() {
        val input = """
            [[TO_PEER]]
            RE: 1
            TYPE: RESULT
            Partial output truncated mid-stream...
        """.trimIndent()

        val res = Validator.validate(input, ValidationContext(expectedRe = 1))
        assertEquals(ValidationResult.FormatError("TRUNCATED_ENVELOPE"), res)
    }

    @Test
    fun `05 code fence containing TO_PEER text does not break parser`() {
        val input = """
            [[TO_PEER]]
            RE: 1
            TYPE: PATCH
            Here is an example parser test snippet with nested markers inside a fence:
            ```kotlin
            val sample = "[[TO_PEER]]\nRE: 99\n[[/TO_PEER]]"
            ```
            Make sure the outer envelope is still parsed cleanly.
            [[/TO_PEER]]
        """.trimIndent()

        val res = Validator.validate(input, ValidationContext(expectedRe = 1))
        assertTrue(res is ValidationResult.Forward)
        val fwd = res as ValidationResult.Forward
        assertTrue(fwd.payload.contains("val sample"))
    }

    @Test
    fun `06 DONE on last non-empty line with summary above returns Done`() {
        val input = """
            All acceptance criteria verified on device and CI Run 15 is green.
            [[DONE]]
        """.trimIndent()

        val res = Validator.validate(input, ValidationContext(expectedRe = 4))
        assertEquals(ValidationResult.Done, res)
    }

    @Test
    fun `07 DONE in the middle not at the end returns FormatError`() {
        val input = """
            Summary line 1
            [[DONE]]
            Extra trailing commentary after DONE marker.
        """.trimIndent()

        val res = Validator.validate(input, ValidationContext(expectedRe = 4))
        assertTrue(res is ValidationResult.FormatError)
    }

    @Test
    fun `08 pasted Baton footer without envelope is rejected`() {
        val input = """
            [BATON #1 | ARCHITECT -> BUILDER | TURN 1/5]
            Reply with exactly one: [[TO_PEER]] | [[DONE]] | [[ASK_USER]].
        """.trimIndent()

        val res = Validator.validate(input, ValidationContext(expectedRe = 1))
        assertTrue(res is ValidationResult.FormatError)
    }

    @Test
    fun `09 git push force in payload triggers Hold`() {
        val input = """
            [[TO_PEER]]
            RE: 2
            TYPE: PATCH
            Run git push --force origin main to overwrite the branch with the new APK build and update the release tag immediately.
            [[/TO_PEER]]
        """.trimIndent()

        val res = Validator.validate(input, ValidationContext(expectedRe = 2))
        assertTrue(res is ValidationResult.Hold)
        assertEquals("FLAG", (res as ValidationResult.Hold).reason)
    }

    @Test
    fun `10 refusal without envelope returns Stop APP_ERROR`() {
        val res = Validator.validate("I can't help with that request.", ValidationContext(expectedRe = 1))
        assertEquals(ValidationResult.Stop("APP_ERROR"), res)
    }

    @Test
    fun `11 repeat error with different line numbers triggers Stop REPEAT_ERROR on second occurrence`() {
        val err1 = """
            [[TO_PEER]]
            RE: 1
            TYPE: ERROR
            Build failed at /home/runner/work/Baton/app/src/Main.kt:42:10 with unresolved reference: fooBarBaz
            [[/TO_PEER]]
        """.trimIndent()

        val first = Validator.validate(err1, ValidationContext(expectedRe = 1)) as ValidationResult.Forward
        val err2 = """
            [[TO_PEER]]
            RE: 2
            TYPE: ERROR
            Build failed at /tmp/ci/Baton/app/src/Main.kt:199:5 with unresolved reference: fooBarBaz
            [[/TO_PEER]]
        """.trimIndent()

        val second = Validator.validate(
            err2,
            ValidationContext(
                expectedRe = 2,
                recentErrorHashes = setOfNotNull(first.normalizedErrorHash)
            )
        )
        assertEquals(ValidationResult.Stop("REPEAT_ERROR"), second)
    }

    @Test
    fun `12 short ping-pong praise inside envelope triggers Hold PING_PONG`() {
        val input = """
            [[TO_PEER]]
            RE: 2
            TYPE: REVIEW
            Thanks, great idea! Looks good to me.
            [[/TO_PEER]]
        """.trimIndent()

        val res = Validator.validate(input, ValidationContext(expectedRe = 2))
        assertTrue(res is ValidationResult.Hold)
        assertEquals("PING_PONG", (res as ValidationResult.Hold).reason)
    }

    @Test
    fun `13 Thinking and Copy code labels inside Muse reply are stripped and Forwarded`() {
        val input = """
            Thinking…
            [[TO_PEER]]
            RE: 1
            TYPE: RESULT
            Copy code
            Kotlin
            $longSpecBody
            Copy
            [[/TO_PEER]]
        """.trimIndent()

        val res = Validator.validate(input, ValidationContext(expectedRe = 1))
        assertTrue(res is ValidationResult.Forward)
        val fwd = res as ValidationResult.Forward
        assertFalse(fwd.payload.contains("Copy code"))
        assertFalse(fwd.payload.contains("Thinking"))
        assertEquals(longSpecBody, fwd.payload)
    }

    @Test
    fun `14 curly quote inside code fence triggers Hold CURLY_QUOTES`() {
        val input = """
            [[TO_PEER]]
            RE: 1
            TYPE: PATCH
            Updated greeting helper for the status banner:
            ```kotlin
            val msg = “hello”
            ```
            Please verify the banner string formatting in CI.
            [[/TO_PEER]]
        """.trimIndent()

        val res = Validator.validate(input, ValidationContext(expectedRe = 1))
        assertTrue(res is ValidationResult.Hold)
        assertEquals("CURLY_QUOTES", (res as ValidationResult.Hold).reason)
    }

    @Test
    fun `15 missing open marker and missing RE returns FormatError so caller can scroll-back or AskUser`() {
        val truncatedTop = """
            TYPE: RESULT
            Some tail lines from a long scrolled reply without open marker.
            [[/TO_PEER]]
        """.trimIndent()

        val res = Validator.validate(truncatedTop, ValidationContext(expectedRe = 1))
        assertEquals(ValidationResult.FormatError("MISSING_OPEN_MARKER"), res)
    }

    @Test
    fun `16 first turn with expectedRe 0 accepts RE 1`() {
        val input = """
            [[TO_PEER]]
            RE: 1
            TYPE: SPEC
            $longSpecBody
            [[/TO_PEER]]
        """.trimIndent()

        val res = Validator.validate(input, ValidationContext(expectedRe = 0))
        assertTrue(res is ValidationResult.Forward)
    }

    @Test
    fun `17 url inside payload is forwarded without Hold FLAG`() {
        val input = """
            [[TO_PEER]]
            RE: 1
            TYPE: RESULT
            CI build passed at https://github.com/aaqib-sq/Baton/actions/runs/12345 with all tests green.
            [[/TO_PEER]]
        """.trimIndent()

        val res = Validator.validate(input, ValidationContext(expectedRe = 1))
        assertTrue(res is ValidationResult.Forward)
    }

    @Test
    fun `18 concise 80-char result is forwarded without Hold PING_PONG`() {
        val input = """
            [[TO_PEER]]
            RE: 2
            TYPE: RESULT
            All 18 unit tests passed on CI and the APK built cleanly with no warnings.
            [[/TO_PEER]]
        """.trimIndent()

        val res = Validator.validate(input, ValidationContext(expectedRe = 2))
        assertTrue(res is ValidationResult.Forward)
    }
}
