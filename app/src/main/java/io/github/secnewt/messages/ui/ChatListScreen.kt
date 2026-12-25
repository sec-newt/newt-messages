package io.github.secnewt.messages.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import io.github.secnewt.messages.chats.Chat
import io.github.secnewt.messages.chats.ChatSorting
import io.github.secnewt.messages.chats.ChatTab
import io.github.secnewt.ui.TabHeader

private val ChatTab.icon: ImageVector
    get() = when (this) {
        ChatTab.PEOPLE -> Icons.Filled.Person
        ChatTab.GROUPS -> PeopleIcon
        ChatTab.CODES -> Icons.Filled.Notifications
    }

/** Two people, for the Groups tab (Material's "people" icon, Apache 2.0; not in icons-core). */
private val PeopleIcon: ImageVector by lazy {
    ImageVector.Builder(name = "People", defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        .addPath(
            pathData = addPathNodes(
                "M16,11c1.66,0 2.99,-1.34 2.99,-3S17.66,5 16,5c-1.66,0 -3,1.34 -3,3s1.34,3 3,3z" +
                    "M8,11c1.66,0 2.99,-1.34 2.99,-3S9.66,5 8,5C6.34,5 5,6.34 5,8s1.34,3 3,3z" +
                    "M8,13c-2.33,0 -7,1.17 -7,3.5V19h14v-2.5c0,-2.33 -4.67,-3.5 -7,-3.5z" +
                    "M16,13c-0.29,0 -0.62,0.02 -0.97,0.05 1.16,0.84 1.97,1.97 1.97,3.45V19h6v-2.5c0,-2.33 -4.67,-3.5 -7,-3.5z",
            ),
            fill = SolidColor(Color.Black),
        ).build()
}

/** The chat list: one tab each for People, Groups, and Codes & alerts. */
@Composable
fun ChatListScreen(
    chats: List<Chat>,
    tab: ChatTab,
    onTab: (ChatTab) -> Unit,
    onOpen: (Chat) -> Unit,
    time: (Long) -> String,
    onOpenSettings: () -> Unit = {},
    onNewChat: (() -> Unit)? = null,
    /** Search: what's typed, and the messages that match it (from the message store). */
    query: String = "",
    onQuery: ((String) -> Unit)? = null,
    hits: List<io.github.secnewt.messages.chats.SearchHit> = emptyList(),
    /** What to do with the chats picked by long-press. Null hides selecting. */
    onBulk: ((BulkAction, List<Chat>) -> Unit)? = null,
    /** Something shared from another app ("Send a picture to…"); tapping a chat takes it there. */
    sharing: String? = null,
    onCancelShare: () -> Unit = {},
    /** The Archived page's help paragraph still shows; after it's closed (or used) it's a one-line chip. */
    archiveHelp: Boolean = true,
    onArchiveHelpDone: () -> Unit = {},
) {
    // Chats picked by long-press; while any are picked, taps add or remove instead of opening.
    var picked by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(listOf<Long>()) }
    val pickedChats = chats.filter { it.threadId in picked }
    val selecting = picked.isNotEmpty() && onBulk != null
    var confirming by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<BulkAction?>(null) }
    fun toggle(chat: Chat) {
        picked = if (chat.threadId in picked) picked - chat.threadId else picked + chat.threadId
    }
    fun run(action: BulkAction) {
        if (action == BulkAction.UNARCHIVE) onArchiveHelpDone()
        onBulk?.invoke(action, pickedChats)
        picked = emptyList()
    }
    if (selecting) androidx.activity.compose.BackHandler { picked = emptyList() }
    confirming?.let { action ->
        BulkConfirmDialog(action, pickedChats, onConfirm = {
            confirming = null
            run(action)
        }, onCancel = { confirming = null })
    }

    val searching = query.isNotBlank()
    // Archived chats, shown on their own page from the "Archived" button under each tab.
    var viewingArchive by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    val archived = chats.filter { it.archived && ChatSorting.listed(it) }.sortedByDescending { it.lastTimeMillis }
    if (viewingArchive && archived.isEmpty()) viewingArchive = false
    if (viewingArchive && !selecting) androidx.activity.compose.BackHandler { viewingArchive = false }
    // Swipe left and right between People, Groups, and Codes & alerts; the tabs follow.
    val pager = androidx.compose.foundation.pager.rememberPagerState(initialPage = tab.ordinal) { ChatTab.entries.size }
    androidx.compose.runtime.LaunchedEffect(tab) { if (pager.currentPage != tab.ordinal) pager.animateScrollToPage(tab.ordinal) }
    androidx.compose.runtime.LaunchedEffect(pager) {
        androidx.compose.runtime.snapshotFlow { pager.settledPage }.collect { page -> onTab(ChatTab.entries[page]) }
    }

    Scaffold(
        topBar = {
            if (selecting) SelectionBar(pickedChats, onAction = { action -> if (action.confirm) confirming = action else run(action) }, onCancel = { picked = emptyList() })
        },
        bottomBar = { ChatTabBar(chats, tab, onTab) },
        floatingActionButton = {
            if (onNewChat != null && !selecting) {
                // A plain + is clear enough on its own, and it covers far less of the list.
                androidx.compose.material3.FloatingActionButton(
                    onClick = onNewChat,
                    modifier = Modifier.size(72.dp),
                ) { Icon(Icons.Filled.Add, contentDescription = "New message", modifier = Modifier.size(36.dp)) }
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp)) {
                if (!selecting && viewingArchive) {
                    io.github.secnewt.ui.ScreenHeader("Archived", onBack = { viewingArchive = false })
                } else if (!selecting) {
                    TabHeader(if (searching) "Search" else tab.label, onOpenSettings)
                }
                if (sharing != null && !selecting) ShareBanner(sharing, onCancelShare)
                if (onQuery != null && !selecting && !viewingArchive) {
                    androidx.compose.material3.OutlinedTextField(
                        value = query,
                        onValueChange = onQuery,
                        label = { Text("Search chats and messages") },
                        singleLine = true,
                        colors = io.github.secnewt.ui.neonFieldColors(),
                        textStyle = MaterialTheme.typography.bodyLarge,
                        trailingIcon = if (searching) {
                            (
                                {
                                    androidx.compose.material3.TextButton(onClick = { onQuery("") }) { Text("Clear") }
                                }
                                )
                        } else {
                            null
                        },
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    )
                }
            }
            if (viewingArchive) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 96.dp),
                ) {
                    item { ArchiveHelp(archiveHelp, onArchiveHelpDone) }
                    items(archived, key = { it.threadId }) { chat ->
                        ChatRow(
                            chat,
                            time(chat.lastTimeMillis),
                            picked = if (onBulk != null) chat.threadId in picked else null,
                            onLongPress = if (onBulk != null) ({ toggle(chat) }) else null,
                        ) { if (selecting) toggle(chat) else onOpen(chat) }
                        HorizontalDivider()
                    }
                }
            } else if (searching) {
                SearchResults(chats, query, hits, time, onOpen)
            } else {
                androidx.compose.foundation.pager.HorizontalPager(state = pager, modifier = Modifier.weight(1f)) { page ->
                    val pageTab = ChatTab.entries[page]
                    val shown = ChatSorting.inTab(chats, pageTab)
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        // Room at the bottom so the New message button never covers the last chat.
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 96.dp),
                    ) {
                        if (shown.isEmpty()) {
                            item {
                                Text(
                                    emptyText(pageTab),
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(vertical = 24.dp),
                                )
                            }
                        }
                        items(shown, key = { it.threadId }) { chat ->
                            ChatRow(
                                chat,
                                time(chat.lastTimeMillis),
                                picked = if (onBulk != null) chat.threadId in picked else null,
                                onLongPress = if (onBulk != null) ({ toggle(chat) }) else null,
                            ) { if (selecting) toggle(chat) else onOpen(chat) }
                            HorizontalDivider()
                        }
                        // Under the list: the way to archived chats, with how many there are.
                        if (archived.isNotEmpty() && !selecting) {
                            item(key = "archived") {
                                io.github.secnewt.ui.NewtButton(
                                    "Archived (${archived.size})",
                                    onClick = { viewingArchive = true },
                                    icon = NewtIcons.Archive,
                                    modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * How archiving works, said once: a paragraph with a close button until it's closed or a chat
 * is unarchived, then just a one-line reminder.
 */
@Composable
private fun ArchiveHelp(full: Boolean, onDone: () -> Unit) {
    if (full) {
        Row(verticalAlignment = Alignment.Top, modifier = Modifier.padding(vertical = 8.dp)) {
            Text(
                "Archived chats come back on their own when someone writes. To bring one back now, " +
                    "hold it and choose Unarchive, or turn off Archive in its details.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            BarAction(Icons.Filled.Close, "Close this tip", onClick = onDone)
        }
    } else {
        Text(
            "Back on their own when someone writes",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(vertical = 12.dp),
        )
    }
}

/** What can be done to several picked chats at once. */
enum class BulkAction(val label: String, val confirm: Boolean) {
    PIN("Pin", false),
    UNPIN("Unpin", false),
    MUTE("Mute", false),
    UNMUTE("Unmute", false),
    MARK_READ("Mark read", false),
    ARCHIVE("Archive", false),
    UNARCHIVE("Unarchive", false),
    BLOCK("Block", true),
    DELETE("Delete", true),
}

/**
 * The top bar while chats are picked: ✕, how many, 🗑 Delete, and ⋮ for the rest, in words.
 * Pin, Mute and Archive say "Unpin", "Unmute" and "Unarchive" when every picked chat already is.
 */
@Composable
internal fun SelectionBar(picked: List<Chat>, onAction: (BulkAction) -> Unit, onCancel: () -> Unit) {
    androidx.compose.material3.Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(
            Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BarAction(Icons.Filled.Close, "Done picking", onClick = onCancel)
            Text(
                if (picked.size == 1) "1 picked" else "${picked.size} picked",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f).padding(start = 8.dp).semantics {
                    contentDescription = if (picked.size == 1) "1 chat picked" else "${picked.size} chats picked"
                    liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite
                },
            )
            BarAction(NewtIcons.Delete, "Delete", tint = MaterialTheme.colorScheme.error) { onAction(BulkAction.DELETE) }
            var menu by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
            Box {
                BarAction(Icons.Filled.MoreVert, "More actions") { menu = true }
                androidx.compose.material3.DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    @Composable
                    fun item(action: BulkAction, icon: ImageVector, danger: Boolean = false) =
                        androidx.compose.material3.DropdownMenuItem(
                            text = {
                                Text(
                                    action.label,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                                )
                            },
                            leadingIcon = {
                                Icon(icon, contentDescription = null, tint = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                            },
                            onClick = {
                                menu = false
                                onAction(action)
                            },
                            modifier = Modifier.heightIn(min = 56.dp),
                        )
                    item(if (picked.all { it.pinned }) BulkAction.UNPIN else BulkAction.PIN, NewtIcons.Pin)
                    item(if (picked.all { it.muted }) BulkAction.UNMUTE else BulkAction.MUTE, NewtIcons.Muted)
                    item(BulkAction.MARK_READ, NewtIcons.MarkRead)
                    item(if (picked.all { it.archived }) BulkAction.UNARCHIVE else BulkAction.ARCHIVE, NewtIcons.Archive)
                    item(BulkAction.BLOCK, NewtIcons.Block, danger = true)
                }
            }
        }
    }
}

@Composable
private fun BulkConfirmDialog(action: BulkAction, picked: List<Chat>, onConfirm: () -> Unit, onCancel: () -> Unit) {
    val people = picked.flatMap { it.people }.distinctBy { it.address }
    val (title, body) = when (action) {
        BulkAction.DELETE -> (if (picked.size == 1) "Delete this chat?" else "Delete ${picked.size} chats?") to
            "Every message in them is deleted from this phone, for every messaging app. This can't be undone."
        else -> (if (people.size == 1) "Block ${people.first().shownName}?" else "Block ${people.size} people?") to
            "Android turns away texts and calls from them, in every app, including Newt Phone. " +
            "You can unblock each one from a chat's details or Newt Phone's block list."
    }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(title) },
        text = { Text(body, style = MaterialTheme.typography.bodyLarge) },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = onConfirm, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(action.label, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            androidx.compose.material3.TextButton(onClick = onCancel, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("Cancel", style = MaterialTheme.typography.titleMedium)
            }
        },
    )
}

@Composable
private fun SearchResults(chats: List<Chat>, query: String, hits: List<io.github.secnewt.messages.chats.SearchHit>, time: (Long) -> String, onOpen: (Chat) -> Unit) {
    val people = io.github.secnewt.messages.chats.Search.chats(chats.filter(ChatSorting::listed), query)
    LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 96.dp)) {
        if (people.isEmpty() && hits.isEmpty()) {
            item { Text("Nothing matches “${query.trim()}”.", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(vertical = 16.dp)) }
        }
        if (people.isNotEmpty()) item { io.github.secnewt.ui.SectionLabel("Chats") }
        items(people, key = { "c" + it.threadId }) { chat ->
            ChatRow(chat, time(chat.lastTimeMillis), picked = null, onLongPress = null) { onOpen(chat) }
            HorizontalDivider()
        }
        if (hits.isNotEmpty()) item { io.github.secnewt.ui.SectionLabel("Messages", modifier = Modifier.padding(top = 12.dp)) }
        items(hits.mapNotNull { hit -> chats.firstOrNull { it.threadId == hit.threadId }?.let { hit to it } }) { (hit, chat) ->
            ChatRow(
                chat.copy(lastMessage = io.github.secnewt.messages.chats.Search.excerpt(hit.body, query), unread = 0, pinned = false),
                time(hit.timeMillis),
                picked = null,
                onLongPress = null,
            ) { onOpen(chat) }
            HorizontalDivider()
        }
    }
}

private fun emptyText(tab: ChatTab) = when (tab) {
    ChatTab.PEOPLE -> "No chats yet."
    ChatTab.GROUPS -> "No group chats yet."
    ChatTab.CODES -> "Sign-in codes, delivery notices and other automatic texts land here."
}

/**
 * One chat in the list. Unread chats are hard to miss: a thick bar in the accent color down
 * the left, a tinted background, bold words, and the count in a big pill. [picked] is null
 * when selecting isn't offered, otherwise whether this chat is picked.
 */
@Composable
private fun ChatRow(chat: Chat, time: String, picked: Boolean?, onLongPress: (() -> Unit)?, onClick: () -> Unit) {
    val unread = chat.unread > 0
    val spoken = buildString {
        if (picked == true) append("Picked. ")
        append(chat.title)
        if (chat.pinned) append(", pinned")
        if (chat.muted) append(", muted")
        if (unread) append(", ${chat.unread} unread")
        when {
            chat.draft != null -> append(". Draft: ${chat.draft}")
            chat.failed -> append(". Not sent: ${chat.lastMessage}")
            else -> append(". ${chat.lastMessage}")
        }
        append(". $time")
    }
    val accent = MaterialTheme.colorScheme.primary
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .background(
                when {
                    picked == true -> MaterialTheme.colorScheme.secondaryContainer
                    unread -> MaterialTheme.colorScheme.surfaceContainerHigh
                    else -> Color.Transparent
                },
            )
            .combinedClickable(
                role = Role.Button,
                onClick = onClick,
                onLongClick = onLongPress,
                onLongClickLabel = if (onLongPress != null) "Pick" else null,
            )
            .clearAndSetSemantics {
                contentDescription = spoken
                onClick(label = "Open chat") {
                    onClick()
                    true
                }
                // Screen readers get picking as an action, since a long press is hard to find.
                if (onLongPress != null) {
                    customActions = listOf(
                        CustomAccessibilityAction(if (picked == true) "Unpick" else "Pick") {
                            onLongPress()
                            true
                        },
                    )
                }
            }
            .padding(end = 4.dp),
    ) {
        Box(Modifier.width(6.dp).heightIn(min = 72.dp).background(if (unread) accent else Color.Transparent))
        if (picked == true) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.size(48.dp).background(accent, CircleShape)) {
                Icon(Icons.Filled.Check, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimary)
            }
        } else {
            if (chat.isGroup) GroupAvatar(chat) else Avatar(chat.title, chat.people.firstOrNull()?.photo, color = chat.people.firstOrNull()?.let(chat::hue)?.fill)
        }
        Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // Pin and mute as icons in the house colors, sized to the name beside them.
                val mark = with(androidx.compose.ui.platform.LocalDensity.current) { MaterialTheme.typography.titleMedium.fontSize.toDp() }
                if (chat.pinned) Icon(NewtIcons.Pin, contentDescription = null, tint = accent, modifier = Modifier.padding(end = 4.dp).size(mark))
                if (chat.muted) Icon(NewtIcons.Muted, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(end = 4.dp).size(mark))
                Text(
                    chat.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = if (unread) FontWeight.ExtraBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    time,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (unread) FontWeight.Bold else FontWeight.Normal,
                    color = if (unread) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    // An unsent draft shows instead of the last message, so it's easy to find again.
                    // A message that didn't go says so, in the danger color with a warning sign.
                    when {
                        chat.draft != null -> androidx.compose.ui.text.buildAnnotatedString {
                            withStyle(androidx.compose.ui.text.SpanStyle(color = accent, fontWeight = FontWeight.Bold)) { append("Draft: ") }
                            append(chat.draft.lines().joinToString(" "))
                        }
                        chat.failed -> androidx.compose.ui.text.buildAnnotatedString {
                            withStyle(androidx.compose.ui.text.SpanStyle(color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)) { append("⚠ Not sent: ") }
                            append(chat.lastMessage)
                        }
                        else -> androidx.compose.ui.text.AnnotatedString(chat.lastMessage)
                    },
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (unread) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = if (unread) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (unread) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .padding(start = 8.dp)
                            .heightIn(min = 32.dp)
                            .widthIn(min = 32.dp)
                            .background(accent, androidx.compose.foundation.shape.RoundedCornerShape(16.dp))
                            .padding(horizontal = 10.dp),
                    ) {
                        Text(chat.unread.toString(), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimary)
                    }
                }
            }
        }
    }
}

/** A contact's photo when there is one, otherwise their first letter on their color. */
@Composable
fun Avatar(name: String, photo: String?, size: Int = 48, color: Color? = null) {
    if (photo == null) return Initial(name, size, color)
    val context = androidx.compose.ui.platform.LocalContext.current
    val image by androidx.compose.runtime.produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, photo) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Pictures.thumbnail(context, photo, maxPx = 256) }
    }
    val loaded = image
    if (loaded == null) {
        Initial(name, size, color)
    } else {
        androidx.compose.foundation.Image(
            loaded,
            contentDescription = null,
            contentScale = androidx.compose.ui.layout.ContentScale.Crop,
            modifier = Modifier.size(size.dp).clip(CircleShape),
        )
    }
}

/**
 * A group: two of its people overlapping, each on their own color, so groups look different
 * from each other at a glance (not all one letter). The letters stay this size at any text size.
 */
@Composable
fun GroupAvatar(chat: Chat, size: Int = 48) {
    val two = chat.people.take(2)
    val small = (size * 0.66f).toInt()
    val letter = with(androidx.compose.ui.platform.LocalDensity.current) { maxOf(17f, small * 0.55f).dp.toSp() }
    val ring = MaterialTheme.colorScheme.background
    Box(Modifier.size(size.dp)) {
        two.forEachIndexed { i, person ->
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .align(if (i == 0) Alignment.TopStart else Alignment.BottomEnd)
                    .size(small.dp)
                    .background(ring, CircleShape)
                    .padding(1.5.dp)
                    .background(chat.hue(person).fill, CircleShape),
            ) {
                Text(
                    person.shownName.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "#",
                    fontSize = letter,
                    fontWeight = FontWeight.Bold,
                    color = OnPersonColor,
                )
            }
        }
    }
}

/** A person's (or group's) first letter on their color. */
@Composable
fun Initial(name: String, size: Int = 48, color: Color? = null) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.size(size.dp).background(color ?: personColor(name), CircleShape),
    ) {
        Text(
            name.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "#",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = OnPersonColor,
        )
    }
}

/** Bottom tabs, with the word always shown and an unread count on each. */
@Composable
private fun ChatTabBar(chats: List<Chat>, selected: ChatTab, onSelect: (ChatTab) -> Unit) {
    NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        ChatTab.entries.forEach { tab ->
            val unread = ChatSorting.inTab(chats, tab).sumOf { it.unread }
            NavigationBarItem(
                selected = tab == selected,
                onClick = { onSelect(tab) },
                // The count sits beside the icon, not on top of it, so it stays readable at large text.
                icon = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Icon(tab.icon, contentDescription = null)
                        if (unread > 0) {
                            Text(
                                if (unread > 99) "99+" else unread.toString(),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (tab == selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onError,
                                modifier = Modifier
                                    .background(if (tab == selected) Color.Transparent else MaterialTheme.colorScheme.error, androidx.compose.foundation.shape.RoundedCornerShape(10.dp))
                                    .padding(horizontal = 6.dp),
                            )
                        }
                    }
                },
                label = {
                    Text(
                        if (tab == ChatTab.CODES) "Codes" else tab.label,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = if (tab == selected) FontWeight.Bold else FontWeight.Medium,
                    )
                },
                alwaysShowLabel = true,
                modifier = Modifier.semantics {
                    contentDescription = tab.label + if (unread > 0) ", $unread unread" else ""
                },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = MaterialTheme.colorScheme.onPrimary,
                    indicatorColor = MaterialTheme.colorScheme.primary,
                    selectedTextColor = MaterialTheme.colorScheme.onSurface,
                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                ),
            )
        }
    }
}

/** "Send a picture to…" over the chat list, so it's clear a tap on a chat sends there. */
@Composable
private fun ShareBanner(label: String, onCancel: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp)
            .background(MaterialTheme.colorScheme.primaryContainer, androidx.compose.foundation.shape.RoundedCornerShape(12.dp))
            .padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
    ) {
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            Text(label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimaryContainer)
            Text("Tap a chat, or + for a new message", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onPrimaryContainer)
        }
        androidx.compose.material3.TextButton(onClick = onCancel, modifier = Modifier.heightIn(min = 48.dp)) {
            Text("Cancel", style = MaterialTheme.typography.titleMedium)
        }
    }
}
