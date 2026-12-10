package io.github.natank25.ui

import javax.swing.plaf.basic.BasicHTML

/**
 * GitHub text for Swing components that render text starting with `<html>` as HTML (labels, menu items, tooltips).
 * A leading space keeps such text plain, which matters because Swing HTML can instantiate classes.
 */
fun plainForSwing(text: String): String = if (BasicHTML.isHTMLString(text)) " $text" else text
