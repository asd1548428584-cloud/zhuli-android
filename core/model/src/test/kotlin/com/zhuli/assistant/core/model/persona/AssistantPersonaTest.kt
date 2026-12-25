package com.zhuli.assistant.core.model.persona

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class AssistantPersonaTest {

    @Test
    fun defaultsAreValid() {
        assertThat(PersonaPolicy.validate(AssistantPersona())).isEqualTo(PersonaValidation.Valid)
    }

    @Test
    fun humorOutOfRangeInvalid() {
        val v = PersonaPolicy.validate(AssistantPersona(humor = 5))
        assertThat(v).isInstanceOf(PersonaValidation.Invalid::class.java)
        assertThat((v as PersonaValidation.Invalid).reason).isEqualTo("HUMOR_OUT_OF_RANGE")
    }

    @Test
    fun proactivenessOutOfRangeInvalid() {
        val v = PersonaPolicy.validate(AssistantPersona(proactiveness = -1))
        assertThat(v).isInstanceOf(PersonaValidation.Invalid::class.java)
    }

    @Test
    fun boundariesValid() {
        assertThat(PersonaPolicy.validate(AssistantPersona(humor = 0, proactiveness = 0)))
            .isEqualTo(PersonaValidation.Valid)
        assertThat(PersonaPolicy.validate(AssistantPersona(humor = 3, proactiveness = 3)))
            .isEqualTo(PersonaValidation.Valid)
    }

    @Test
    fun personaNeverAffectsSafety() {
        assertThat(PersonaPolicy.AFFECTS_SAFETY).isFalse()
    }
}