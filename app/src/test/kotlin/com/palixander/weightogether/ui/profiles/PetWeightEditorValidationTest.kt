package com.palixander.weightogether.ui.profiles

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PetWeightEditorValidationTest {
    @Test fun `formatter rounds half even to three decimals and removes trailing zeroes`() {
        assertEquals("4.12", canonicalPetWeight(4.1200000000000045))
        assertEquals("4.124", canonicalPetWeight(4.1245))
        assertEquals("4.126", canonicalPetWeight(4.1255))
    }

    @Test fun `parser accepts decimal separators and rejects invalid precision and non-positive values`() {
        assertEquals(0.001, parsePetWeightInput("0,001")!!, 0.0)
        assertEquals(4.125, parsePetWeightInput("4.125")!!, 0.0)
        assertEquals(4.0, parsePetWeightInput("4")!!, 0.0)
        listOf("", "0", "-1", "weight", "4.1234").forEach { assertNull(parsePetWeightInput(it)) }
    }

    @Test fun `canonical equivalents are no op and a changed valid value can save`() {
        val editor = PetWeightEditorState("id", "Луна", "date", 4.12, "4,120")
        assertFalse(editor.canSave)
        assertTrue(editor.copy(weightInput = "4,121").canSave)
        assertFalse(editor.copy(weightInput = "4,121", isSaving = true).canSave)
        assertFalse(editor.copy(weightInput = "4,121", isUnavailable = true).canSave)
    }

    @Test fun `comment change alone enables save while unchanged normalized comment does not`() {
        val editor = PetWeightEditorState("id", "Луна", "date", 4.12, "4,12")
        assertFalse(editor.canSave)
        assertFalse(editor.copy(commentInput = "").canSave)
        assertFalse(editor.copy(commentInput = "   ").canSave)
        assertTrue(editor.copy(commentInput = "note").canSave)
        assertTrue(editor.copy(commentInput = "note", isSaving = true).canSave.not())
        assertTrue(editor.copy(commentInput = "note", isUnavailable = true).canSave.not())

        val withComment = editor.copy(commentInput = "old note", originalComment = "old note")
        assertFalse(withComment.canSave)
        assertFalse(withComment.commentChanged)
        assertFalse(withComment.copy(commentInput = "  old   note ").commentChanged)
        assertFalse(withComment.copy(commentInput = "  old   note ").canSave)
        assertTrue(withComment.copy(commentInput = "new note").canSave)
        assertTrue(withComment.copy(commentInput = "").canSave)
    }

    @Test fun `too long normalized comment blocks save even when weight changed`() {
        val editor = PetWeightEditorState("id", "Луна", "date", 4.12, "4,125")
        assertTrue(editor.canSave)
        assertTrue(editor.commentInput.isEmpty())
        assertFalse(editor.copy(commentInput = "x".repeat(201)).canSave)
        assertTrue(editor.copy(commentInput = "x".repeat(201)).weightChanged)
        assertFalse(editor.copy(commentInput = "x ".repeat(101)).canSave)
        assertTrue(editor.copy(commentInput = "   " + "x".repeat(200) + "   ").canSave)
        assertTrue(editor.copy(commentInput = " ".repeat(500)).canSave)
    }

    @Test fun `weight change and comment change are tracked independently`() {
        val editor = PetWeightEditorState(
            measurementId = "id",
            petName = "Луна",
            measuredAtText = "date",
            originalWeightKg = 4.12,
            weightInput = "4,12",
            commentInput = "old",
            originalComment = "old",
        )
        assertFalse(editor.weightChanged)
        assertFalse(editor.commentChanged)
        assertFalse(editor.canSave)
        val weightOnly = editor.copy(weightInput = "4,130")
        assertTrue(weightOnly.weightChanged)
        assertFalse(weightOnly.commentChanged)
        assertTrue(weightOnly.canSave)
        val commentOnly = editor.copy(commentInput = "  new   note ")
        assertFalse(commentOnly.weightChanged)
        assertTrue(commentOnly.commentChanged)
        assertTrue(commentOnly.canSave)
    }
}
