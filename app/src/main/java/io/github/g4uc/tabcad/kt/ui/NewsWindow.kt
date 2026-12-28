package io.github.g4uc.tabcad.kt.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import io.github.g4uc.tabcad.kt.tr

/** What the update brought. [news] are the versions since [before], the newest one first; null: it is not known which one was here. */
@Composable
fun NewsWindow(news: List<Pair<String, List<String>>>, before: String?, onClose: () -> Unit) {
    val c = LocalPalette.current
    val shape = RoundedCornerShape(6.dp)
    ScaledDialog(onClose, DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false)) {
        Column(Modifier.padding(12.dp).widthIn(max = 520.dp).background(c.panel, shape).border(1.dp, c.line, shape)) {
            Label(tr("What is new in version {0}", news.first().first), Modifier.padding(start = 18.dp, end = 18.dp, top = 14.dp), 17, bold = true, lines = 2)
            Label(if (before != null) tr("Compared with version {0}, which you had before.", before) else tr("Compared with the version before."), Modifier.padding(start = 18.dp, end = 18.dp, top = 2.dp, bottom = 4.dp), 12, c.dim, lines = 2)
            Column(Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp)) {
                for ((version, changes) in news) {
                    if (news.size > 1) Label(tr("Version {0}", version), Modifier.padding(top = 10.dp), 14, c.accent, bold = true)
                    for (change in changes) Row(Modifier.padding(top = 8.dp)) {
                        Label("•", Modifier.padding(end = 8.dp), 14, c.accent)
                        Label(change, size = 14, lines = 6)
                    }
                }
            }
            DialogButton("OK", onClose, Modifier.align(Alignment.End).padding(horizontal = 18.dp, vertical = 14.dp), primary = true)
        }
    }
}
