package com.tqii.liveclass

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/** A class of another teacher that the main admin opened to me. callId: the class runs now. */
data class WatchClass(
    val studentId: String, val student: String, val teacherId: String, val teacher: String,
    val days: List<String>, val time: String?, val callId: String?
)

/** Enter while they run; nothing is shown to anyone without such a class. */
fun LazyListScope.watchPart(list: List<WatchClass>, onJoin: (WatchClass, String) -> Unit) {
    if (list.isEmpty()) return
    item(key = "watch") { SectionTitle(tr("যে ক্লাসগুলো দেখতে পারবেন", "Classes you may look into")) }
    items(list, key = { "w" + it.studentId }) { c ->
        Row(Modifier.fillMaxWidth().panel(18.dp, if (c.callId != null) Color(0xFF7FD9A9) else Line).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            InitialAvatar(c.student, 46.dp); Spacer(Modifier.width(11.dp))
            Column(Modifier.weight(1f)) {
                Title(c.student, maxLines = 1); Line2(Icons.Rounded.Person, c.teacher)
                if (c.callId != null) Line2(Icons.Rounded.Sensors, tr("ক্লাস চলছে", "Class is on"), Success)
                else if (c.time != null) Line2(Icons.Rounded.Schedule, time12(c.time) + if (c.days.isEmpty()) "" else " · " + daysLabel(c.days))
            }
            if (c.callId != null) { Spacer(Modifier.width(8.dp)); MainButton(tr("ঢুকুন", "Join"), icon = Icons.Rounded.Videocam, tone = ToneGreen) { onJoin(c, c.callId) } }
        }
    }
}
