package ru.arc.util

import net.kyori.adventure.text.TextComponent
import net.kyori.adventure.text.TranslatableComponent
import net.kyori.adventure.text.flattener.ComponentFlattener

// Adventure 5 changed the JVM return type of basic().toBuilder(). Start with the
// common builder API and use the server's basic mapping for other component types.
internal val translationKeyFlattener: ComponentFlattener = ComponentFlattener.builder()
    .mapper(TextComponent::class.java, TextComponent::content)
    .mapper(TranslatableComponent::class.java, TranslatableComponent::key)
    .unknownMapper { component ->
        // The outer flattener visits the children with their own styles.
        buildString {
            ComponentFlattener.basic().flatten(component.children(emptyList())) { append(it) }
        }
    }
    .build()
