package com.darkflix.tv.core

/** A text of `strings.xml`, named without Android's `R`. `Texts` lists them all and is generated. */
@JvmInline
value class TextKey(val name: String)

/** A plural of `strings.xml`. `Plurals` lists them all and is generated. */
@JvmInline
value class PluralKey(val name: String)
