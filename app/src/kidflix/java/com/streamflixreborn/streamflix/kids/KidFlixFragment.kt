package com.streamflixreborn.streamflix.kids

import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.first
import com.streamflixreborn.streamflix.utils.ServerAvailability
import androidx.core.widget.doAfterTextChanged
import kotlinx.coroutines.delay
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.LinearLayoutManager
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.content.res.ColorStateList
import android.graphics.drawable.StateListDrawable
import androidx.activity.OnBackPressedCallback
import android.os.Bundle
import android.view.KeyEvent
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import com.bumptech.glide.Glide
import com.streamflixreborn.streamflix.BuildConfig
import com.streamflixreborn.streamflix.R
import com.streamflixreborn.streamflix.database.AppDatabase
import com.streamflixreborn.streamflix.models.Movie
import com.streamflixreborn.streamflix.models.TvShow
import com.streamflixreborn.streamflix.models.Video
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.streamflixreborn.streamflix.utils.TMDb3
import com.streamflixreborn.streamflix.utils.TMDb3.w500
import com.streamflixreborn.streamflix.utils.UserPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class KidFlixFragment : Fragment() {
    private val hidden get() = requireContext().getSharedPreferences("kidflix_hidden", Context.MODE_PRIVATE)
    private lateinit var body: LinearLayout
    private lateinit var status: TextView
    private var shelf: Shelf? = null
    private var query = ""
    private var page = 0
    private var more = false
    private var job: Job? = null
    private val titles = mutableListOf<KidTitle>()
    private val cardWidth get() = ((resources.configuration.screenWidthDp - 172) / 3.75f).toInt().coerceAtLeast(100)
    private val gridCardWidth get() = (resources.configuration.screenWidthDp - 172) / 4
    private val cardHeight get() = (cardWidth - 8) * 9 / 16
    private fun dp(n: Int) = (resources.displayMetrics.density * n).toInt()
    private fun column() = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }
    private val ink = Color.rgb(18, 33, 54)
    private val mint = Color.rgb(139, 240, 205)

    private fun tile(color: Int) = GradientDrawable().apply {
        cornerRadius = dp(8).toFloat()
        setColor(color)
    }

    private fun focusBackground() = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_focused), tile(mint))
        addState(intArrayOf(android.R.attr.state_selected), tile(Color.rgb(34, 114, 109)))
        addState(intArrayOf(), tile(Color.rgb(38, 57, 81)))
    }

    private fun button(text: String, action: () -> Unit) = Button(requireContext()).apply {
        this.text = text
        isAllCaps = false
        minHeight = dp(36)
        minimumHeight = dp(36)
        setPadding(dp(15), 0, dp(15), 0)
        backgroundTintList = null
        background = focusBackground()
        setTextColor(ColorStateList(arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf()), intArrayOf(ink, Color.WHITE)))
        setOnClickListener { action() }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, state: Bundle?): View {
        val shell = LinearLayout(requireContext()).apply { setBackgroundColor(Color.rgb(19, 38, 66)) }
        val rail = column().apply {
            setBackgroundColor(ink)
            setPadding(dp(10), dp(18), dp(10), dp(12))
        }
        shell.addView(rail, dp(144), -1)
        rail.addView(label("KidFlix", 25f).apply {
            setTextColor(mint)
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(8), 0, 0, dp(16))
        })
        destinations.clear()
        for (entry in Destination.values()) {
            if (entry == Destination.SETTINGS) rail.addView(View(requireContext()), LinearLayout.LayoutParams(1, 0, 1f))
            val item = button(entry.caption) { navigate(entry); focusContent() }
            item.setOnKeyListener { _, key, event ->
                val entries = Destination.values()
                when (key) {
                    KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_UP -> {
                        if (event.action == KeyEvent.ACTION_DOWN) {
                            val step = if (key == KeyEvent.KEYCODE_DPAD_DOWN) 1 else -1
                            entries.getOrNull(entry.ordinal + step)?.let { destinations[it]?.requestFocus() }
                        }
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        if (event.action == KeyEvent.ACTION_DOWN) {
                            focusContent()
                        }
                        true
                    }
                    else -> false
                }
            }
            item.background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), tile(mint))
                addState(intArrayOf(android.R.attr.state_selected), tile(Color.rgb(34, 114, 109)))
                addState(intArrayOf(), tile(ink))
            }
            destinations[entry] = item
            rail.addView(item)
        }
        val stage = FrameLayout(requireContext())
        shell.addView(stage, LinearLayout.LayoutParams(0, -1, 1f))
        val content = column().apply { setPadding(dp(14), 0, dp(14), dp(10)) }
        searchField = EditText(requireContext()).apply {
            setSingleLine()
            hint = "Search KidFlix"
            setTextColor(Color.WHITE)
            setHintTextColor(Color.LTGRAY)
            setText(query)
            doAfterTextChanged {
                if (!resettingSearch) {
                    val term = it.toString().trim()
                    if (term.equals(query, ignoreCase = true)) return@doAfterTextChanged
                    if (term.length >= 3) open(null, term) else {
                        job?.cancel()
                        nextChunk = null
                        query = term
                        titles.clear()
                        body.removeAllViews()
                        status.text = "Enter at least 3 letters"
                    }
                }
            }
        }
        content.addView(searchField)
        status = label("", 18f)
        content.addView(status)
        body = column()
        scroll = ScrollView(requireContext()).apply {
            addView(body)
            body.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> post { activateVisibleShelves() } }
            setOnScrollChangeListener { _: View, _: Int, _: Int, _: Int, _: Int ->
                activateVisibleShelves()
                checkScrollEnd()
            }
        }
        content.addView(scroll)
        stage.addView(content)
        return FrameLayout(requireContext()).apply { addView(shell) }
    }

    private enum class Destination(val caption: String) {
        SEARCH("Search"), HOME("Home"), SHOWS("TV Shows"), MOVIES("Movies"), CHANNELS("Channels"), APPS("Apps"), SETTINGS("Settings")
    }
    private var destination = Destination.HOME
    private var sort = "Featured"
    private var collection: String? = null
    private val metadata by lazy {
        com.streamflixreborn.streamflix.StreamFlixApp.instance.assets.open("kidflix_browse.json").bufferedReader().use { org.json.JSONObject(it.readText()) }
    }
    private fun browseInfo(t: KidTitle) = KidDiscovery.metadata(t.key) ?: metadata.optJSONObject(t.key)
    private fun popularity(t: KidTitle) = browseInfo(t)?.optDouble("popularity", 0.0) ?: 0.0
    private fun backdrop(t: KidTitle) = browseInfo(t)?.optString("backdrop")?.takeIf { it.isNotBlank() }
        ?.let { "https://image.tmdb.org/t/p/w780$it" }
    private var liveBrowse: Job? = null

    private fun refreshHome() {
        liveBrowse?.cancel()
        liveBrowse = viewLifecycleOwner.lifecycleScope.launch {
            for (mode in listOf("Featured", "Most Recent")) {
                for (movie in listOf(false, true)) {
                    try { KidDiscovery.livePage(movie, mode, 1) }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { continue }
                }
            }
            if (destination == Destination.HOME && !canGoBack && !body.hasFocus() &&
                currentMovie == null && currentShow == null) home()
        }
    }

    private fun navigate(entry: Destination) {
        channel = null
        collection = null
        liveBrowse?.cancel()
        destination = entry
        sort = "Featured"
        home()
        if (entry == Destination.HOME) refreshHome()
    }
    private fun focusContent() {
        if (destination == Destination.HOME && collection == null && body.findViewWithTag<View>("featured") != null) body.findViewWithTag<View>("featured").requestFocus()
        else if (destination == Destination.SEARCH) searchField.requestFocus()
        else body.post { body.requestFocus(View.FOCUS_FORWARD) }
    }
    private lateinit var searchField: EditText
    private var resettingSearch = false
    private var channelMovies = false
    private var channel: String? = null
    private val destinations = mutableMapOf<Destination, Button>()
    private var nextChunk: (() -> Unit)? = null
    private fun checkScrollEnd() {
        if (scroll.height == 0 || body.height - scroll.scrollY - scroll.height > dp(cardHeight)) return
        val load = nextChunk ?: return
        nextChunk = null
        load()
    }

    private fun onScrollEnd(action: () -> Unit) {
        nextChunk = action
        scroll.post { if (nextChunk === action) checkScrollEnd() }
    }

    private lateinit var scroll: ScrollView
    private val canGoBack get() = shelf != null || query.isNotBlank() || channel != null || collection != null

    private var currentMovie: Pair<KidTitle, TMDb3.Movie.Detail>? = null
    private var homeExpansion: Job? = null
    private var currentShow: Pair<KidTitle, TMDb3.Tv.Detail>? = null
    private var seasonNumber = 0
    private var showStatus: TextView? = null
    private var returnToHero: (() -> Unit)? = null
    private var browseFocus: View? = null
    private lateinit var browseBack: OnBackPressedCallback

    private val browseFocusListener = android.view.ViewTreeObserver.OnGlobalFocusChangeListener { _, _ ->
        browseBack.isEnabled = currentShow != null || currentMovie != null || canGoBack || body.hasFocus()
    }

    override fun onViewCreated(view: View, state: Bundle?) {
        browseBack = object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() {
                if (currentShow == null && currentMovie == null) {
                    if (canGoBack) navigate(destination)
                    else if (!body.hasFocus()) navigate(Destination.HOME)
                    destinations[destination]?.requestFocus()
                    return
                }
                returnToHero?.let { it(); return }
                job?.cancel()
                val frame = requireView() as FrameLayout
                frame.removeViewAt(1)
                frame.getChildAt(0).visibility = View.VISIBLE
                currentMovie = null
                currentShow = null
                showStatus = null
                browseFocus?.requestFocus()
                browseFocus = null
                isEnabled = canGoBack || body.hasFocus()
            }
        }
        view.viewTreeObserver.addOnGlobalFocusChangeListener(browseFocusListener)
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner,browseBack)
        browseBack.isEnabled = canGoBack
        if (shelf != null || query.length >= 3) render() else home()
        if (destination == Destination.HOME && !canGoBack && currentMovie == null && currentShow == null) refreshHome()
        if (currentMovie == null && currentShow == null) destinations[destination]?.requestFocus()
        viewLifecycleOwner.lifecycleScope.launch {
            if (KidDiscovery.refresh() && destination != Destination.SEARCH && !canGoBack && !body.hasFocus() && currentMovie == null && currentShow == null) home()
        }
        currentMovie?.let { (title, movie) -> moviePage(title, movie) }
        currentShow?.let { (title, tv) -> showPage(title, tv) }
    }
    override fun onDestroyView() {
        nextChunk = null
        view?.viewTreeObserver?.removeOnGlobalFocusChangeListener(browseFocusListener)
        job?.cancel()
        showStatus = null
        browseFocus = null
        returnToHero = null
        destinations.clear()
        pendingShelves.clear()
        super.onDestroyView()
    }
    private fun home() {
        nextChunk = null
        job?.cancel()
        shelf = null
        query = ""
        if (searchField.text.isNotEmpty()) {
            resettingSearch = true
            searchField.text.clear()
            resettingSearch = false
        }
        pendingShelves.clear()
        titles.clear()
        collection = null
        body.removeAllViews()
        scroll.scrollTo(0, 0)
        destinations.forEach { (entry, item) -> item.isSelected = entry == destination }
        status.text = channel ?: destination.caption
        browseBack.isEnabled = canGoBack
        homeExpansion?.cancel()
        val catalog by lazy { KidCatalog.catalog.filterNot { hidden.contains(it.key) }.sortedWith(KidCatalog.newestFirst) }
        searchField.visibility = if (destination == Destination.SEARCH) View.VISIBLE else View.GONE
        status.visibility = if (destination == Destination.HOME && collection == null) View.GONE else View.VISIBLE
        channel?.let { channelPage(it, catalog); return }
        when (destination) {
            Destination.HOME -> renderHome()
            Destination.SHOWS, Destination.MOVIES -> {
                val movie = destination == Destination.MOVIES
                val tabs = titleRow()
                val grid = column()
                val letters = button("Choose letter") {}
                body.addView(tabs)
                body.addView(letters)
                body.addView(grid)
                fun display(mode: String) {
                    sort = mode
                    for (i in 0 until tabs.childCount) tabs.getChildAt(i).isSelected = tabs.getChildAt(i).tag == mode
                    liveBrowse?.cancel()
                    nextChunk = null
                    letters.visibility = if (mode == "Alphabetical") View.VISIBLE else View.GONE
                    letters.text = "Choose letter"
                    var initial: String? = null
                    var limit = 50
                    var nextPage: Int? = 1
                    fun draw() {
                        val items = sorted(KidCatalog.catalog.filter { it.shelf.movie == movie && !hidden.contains(it.key) }, mode).filter { initial == null || titleInitial(it) == initial }
                        val focused = grid.findFocus()?.tag
                        grid.removeAllViews()
                        titleGrid(grid, items.take(limit), mode)
                        if (focused != null) grid.findViewWithTag<View>(focused)?.requestFocus()
                        if (initial != null && items.isEmpty()) grid.addView(label("No titles under $initial", 16f))
                        if (items.size > limit || (initial == null && nextPage != null && (mode != "Featured" || items.size < 50))) onScrollEnd {
                            if (items.size > limit) {
                                limit += 50
                                draw()
                            } else {
                                liveBrowse = viewLifecycleOwner.lifecycleScope.launch {
                                    try {
                                        repeat(3) {
                                            val n = nextPage ?: return@repeat
                                            nextPage = if (KidDiscovery.livePage(movie, mode, n)) n + 1 else null
                                        }
                                        limit += 50
                                        draw()
                                    } catch (e: CancellationException) { throw e }
                                    catch (_: Exception) { status.text = "Couldn’t load more titles" }
                                }
                            }
                        }
                    }
                    letters.setOnClickListener {
                        val options = listOf("All", "#") + ('A'..'Z').map(Char::toString)
                        AlertDialog.Builder(requireContext()).setTitle("Choose letter")
                            .setSingleChoiceItems(options.toTypedArray(), options.indexOf(initial ?: "All")) { dialog, index ->
                                dialog.dismiss()
                                liveBrowse?.cancel()
                                nextChunk = null
                                initial = options[index].takeUnless { it == "All" }
                                letters.text = initial ?: "Choose letter"
                                limit = 50
                                scroll.scrollTo(0, 0)
                                draw()
                                grid.requestFocus(View.FOCUS_FORWARD)
                            }.show()
                    }
                    draw()
                    if (mode == "Featured") {
                        val fetch = nextChunk
                        nextChunk = null
                        fetch?.invoke()
                    }
                }
                for (mode in listOf("Featured","Most Recent","Most Popular","Alphabetical")) {
                    tabs.addView(button(mode) { display(mode) }.apply {
                        tag = mode
                        setOnFocusChangeListener { _, focused -> if (focused && sort != mode) display(mode) }
                    })
                }
                display(sort)
            }
            Destination.CHANNELS -> channelCards(catalog)
            Destination.APPS -> {
                val groups = mutableMapOf<String, MutableList<KidTitle>>()
                for (title in catalog) {
                    val apps = KidDiscovery.refreshedApps(title.key) ?: browseInfo(title)?.optJSONArray("apps") ?: continue
                    for (i in 0 until apps.length()) groups.getOrPut(apps.getString(i)) { mutableListOf() }.add(title)
                }
                body.addView(label("US streaming availability • JustWatch via TMDb", 14f))
                brandGrid(groups.keys.sorted()) { name -> collectionPage(name, groups.getValue(name)) }
            }
            Destination.SEARCH -> Unit
            Destination.SETTINGS -> {
                body.addView(button("Hidden titles") { settings(0) })
                body.addView(button("TMDb API key") { settings(1) })
            }
        }
    }

    private fun renderHome() {
        val preferences = hidden
        homeExpansion = viewLifecycleOwner.lifecycleScope.launch {
            val catalog = withContext(Dispatchers.IO) {
                KidCatalog.catalog.filterNot { preferences.contains(it.key) }.sortedWith(KidCatalog.newestFirst)
            }
            val highlights = withContext(Dispatchers.Default) { sorted(catalog, "Featured").take(10) }
            featured(highlights)
            val watching = column()
            val again = column()
            body.addView(watching)
            body.addView(again)
            launch { continueWatching(watching, again, catalog.associateBy { it.key }) }
            kotlinx.coroutines.android.awaitFrame()
            addShelf("Newest Releases", catalog)
            for (genre in KidCatalog.homeGenres) {
                kotlinx.coroutines.android.awaitFrame()
                addShelf(genre, catalog.filter { genre in it.genres })
            }
            for (section in KidCatalog.shelves.sortedByDescending { it.brand == "PBS KIDS" }) {
                val preview = catalog.filter { it.belongsTo(section) }
                if (preview.isEmpty() && section.ids.isEmpty()) continue
                kotlinx.coroutines.android.awaitFrame()
                body.addView(label(section.label, 20f))
                feedRow(preview.take(20), section)
            }
        }
    }

    private fun sorted(items: List<KidTitle>, mode: String): List<KidTitle> {
        val popular = compareByDescending<KidTitle>(::popularity).then(KidCatalog.newestFirst)
        return when (mode) {
            "Featured" -> {
                val format = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
                val calendar = java.util.Calendar.getInstance()
                val today = format.format(calendar.time)
                calendar.add(java.util.Calendar.MONTH, -24)
                val start = format.format(calendar.time)
                items.filter { it.releaseDate.length == 10 && it.releaseDate in start..today && popularity(it) > 0 }
                    .sortedWith(popular).take(50)
            }
            "Most Popular" -> items.sortedWith(popular)
            "Alphabetical" -> items.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
            else -> items.sortedWith(KidCatalog.newestFirst)
        }
    }

    private fun featured(items: List<KidTitle>) {
        if (items.isEmpty()) return
        val row = column()
        val panel = FrameLayout(requireContext()).apply {
            isFocusable = true
            background = focusBackground()
            clipToOutline = true
            setPadding(dp(3), dp(3), dp(3), dp(3))
            tag = "featured"
        }
        val image = ImageView(requireContext()).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(ink)
        }
        panel.addView(image, -1, -1)
        var pendingImage: Job? = null
        val dots = LinearLayout(requireContext()).apply { gravity = Gravity.CENTER }
        repeat(items.size) {
            dots.addView(View(requireContext()), LinearLayout.LayoutParams(dp(5), dp(5)).apply {
                setMargins(dp(2), 0, dp(2), 0)
            })
        }
        var index = 0
        fun show(i: Int) {
            index = (i + items.size) % items.size
            val title = items[index]
            panel.contentDescription = title.name
            pendingImage?.cancel()
            pendingImage = viewLifecycleOwner.lifecycleScope.launch {
                val url = KidDiscovery.artworkUrl(title.key)?.replace("/t/p/w780/", "/t/p/w1280/") ?: return@launch
                val bitmap = try {
                    val file = KidArtwork.localCopy(image.context.applicationContext, url)
                    withContext(Dispatchers.IO) { android.graphics.BitmapFactory.decodeFile(file.path) }
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { null }
                if (bitmap != null) image.setImageBitmap(bitmap)
            }
            for (position in items.indices) {
                dots.getChildAt(position).background = tile(if (position == index) Color.WHITE else Color.GRAY)
            }
        }
        panel.setOnKeyListener { _, key, event ->
            if (key != KeyEvent.KEYCODE_DPAD_LEFT && key != KeyEvent.KEYCODE_DPAD_RIGHT) false
            else {
                if (event.action == KeyEvent.ACTION_DOWN) {
                    if (key == KeyEvent.KEYCODE_DPAD_LEFT && index == 0) destinations[destination]?.requestFocus()
                    else show(index + if (key == KeyEvent.KEYCODE_DPAD_RIGHT) 1 else -1)
                }
                true
            }
        }
        panel.setOnClickListener { select(items[index]) }
        row.addView(panel, -1, resources.displayMetrics.heightPixels * 3 / 5)
        panel.addView(dots, FrameLayout.LayoutParams(-1, dp(20), Gravity.BOTTOM))
        body.addView(row)
        show(0)
    }

    private fun collectionPage(name: String, items: List<KidTitle>) {
        nextChunk = null
        homeExpansion?.cancel()
        collection = name
        pendingShelves.clear()
        body.removeAllViews()
        status.visibility = View.VISIBLE
        status.text = name
        scroll.scrollTo(0,0)
        pagedGrid(body, items.filterNot { hidden.contains(it.key) })
        browseBack.isEnabled = true
        focusContent()
    }

    private fun pagedGrid(parent: LinearLayout, items: List<KidTitle>, offset: Int = 0) {
        titleGrid(parent, items.drop(offset).take(48))
        if (items.size > offset + 48) onScrollEnd { pagedGrid(parent, items, offset + 48) }
    }

    private fun feedRow(initial: List<KidTitle>, section: Shelf? = null, moreAction: (() -> Unit)? = null) {
        val items = initial.toMutableList()
        val list = object : RecyclerView(requireContext()) {
            override fun focusSearch(focused: View, direction: Int): View? {
                val target = super.focusSearch(focused, direction)
                if (direction == View.FOCUS_LEFT || direction == View.FOCUS_RIGHT) {
                    if (target == null || findContainingItemView(target) == null) return if (direction == View.FOCUS_LEFT) destinations[destination] ?: focused else focused
                }
                return target
            }
        }
        val cards = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun getItemCount() = items.size + if (section == null && moreAction == null) 0 else 1
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
                val frame = FrameLayout(requireContext()).apply {
                    layoutParams = RecyclerView.LayoutParams(dp(cardWidth), -1)
                }
                return object : RecyclerView.ViewHolder(frame) {}
            }
            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                val frame = holder.itemView as FrameLayout
                frame.removeAllViews()
                val view = items.getOrNull(position)?.let { card(it) } ?: button("More") {
                    if (moreAction != null) moreAction() else open(section, "")
                }.apply { contentDescription = "More ${section?.label}" }
                if (position < items.size) frame.addView(view, -1, -2)
                else frame.addView(view, FrameLayout.LayoutParams(-1, dp(cardHeight)).apply { setMargins(dp(4), dp(4), dp(4), 0) })
            }
        }
        list.layoutManager = LinearLayoutManager(requireContext(), RecyclerView.HORIZONTAL, false)
        list.isNestedScrollingEnabled = false
        list.itemAnimator = null
        list.setHasFixedSize(true)
        // A fixed-size shelf can participate in TV focus before its cards are needed.
        list.isFocusable = true
        fun activate() {
            if (list.adapter != null || !list.isAttachedToWindow) return
            list.adapter = cards
            if (list.isFocused) list.post { if (list.isFocused) list.getChildAt(0)?.requestFocus(View.FOCUS_FORWARD) }
            if (section != null) viewLifecycleOwner.lifecycleScope.launch {
                KidCatalog.expand(section) { title ->
                    if (list.isAttachedToWindow && !hidden.contains(title.key) && items.none { it.key == title.key }) {
                        val index = items.indexOfFirst { KidCatalog.newestFirst.compare(title, it) < 0 }
                            .let { if (it < 0) items.size else it }
                        if (index < 20) {
                            items.add(index, title)
                            cards.notifyItemInserted(index)
                            if (items.size > 20) { items.removeAt(20); cards.notifyItemRemoved(20) }
                        }
                    }
                }
            }
        }
        list.setOnFocusChangeListener { _, focused -> if (focused) activate() }
        pendingShelves[list] = ::activate
        body.addView(list, -1, dp(cardHeight + 8))
    }

    private val pendingShelves = mutableMapOf<View, () -> Unit>()
    private fun activateVisibleShelves() {
        val top = scroll.scrollY - dp(190)
        val bottom = scroll.scrollY + scroll.height + dp(190)
        val iterator = pendingShelves.iterator()
        while (iterator.hasNext()) {
            val (row, activate) = iterator.next()
            if (row.parent !== body) iterator.remove()
            else if (row.height > 0 && row.bottom >= top && row.top <= bottom) {
                iterator.remove()
                activate()
            }
        }
    }

    private fun titleRow() = object : LinearLayout(requireContext()) {
        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            val step = when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> -1
                KeyEvent.KEYCODE_DPAD_RIGHT -> 1
                else -> return super.dispatchKeyEvent(event)
            }
            val index = indexOfChild(focusedChild)
            if (index < 0) return super.dispatchKeyEvent(event)
            if (event.action == KeyEvent.ACTION_DOWN) {
                if (index == 0 && step < 0 && body.hasFocus()) destinations[destination]?.requestFocus()
                else getChildAt(index + step)?.takeIf { it.isFocusable && it.isShown }?.requestFocus()
            }
            return true
        }
    }

    private fun addShelf(name: String, items: List<KidTitle>) {
        if (items.isEmpty()) return
        body.addView(label(name, 20f).apply {
            setTypeface(null, Typeface.BOLD)
            setPadding(0, dp(12), 0, dp(6))
        })
        feedRow(items.take(20), moreAction = { collectionPage(name, items) })
    }

    private fun channelName(shelf: Shelf) = channelGroup(shelf.brand)
    private fun channelGroup(brand: String) = when (brand) {
        "Fox Kids", "4Kids TV / FoxBox", "The CW4Kids / Toonzai" -> "Fox Kids / 4Kids TV"
        "Disney", "Disney Junior / Playhouse Disney", "Disney XD", "Jetix", "ABC Kids / One Saturday Morning" -> "Disney"
        "Nickelodeon", "Nick Jr.", "Nicktoons" -> "Nickelodeon"
        "Cartoon Network", "Boomerang", "Cartoonito", "Toonami" -> "Cartoon Network"
        "CBeebies", "CBBC" -> "BBC Kids"
        "Hulu / 20th Century", "Hulu" -> "Disney"
        "PBS KIDS" -> "PBS KIDS"
        "Pixar" -> "Disney"
        "Paramount" -> "Nickelodeon"
        "Kids' WB", "HBO Max / Warner Bros." -> "Cartoon Network"
        "DreamWorks", "Peacock / Universal", "Sprout / Universal Kids" -> "Universal / DreamWorks"
        "YTV", "Teletoon" -> "Fox Kids / 4Kids TV"
        "Discovery Kids / The Hub" -> "Discovery Kids"
        "Netflix" -> "Netflix"
        else -> "Family Favorites"
    }

    private fun channelPage(brand: String, catalog: List<KidTitle>) {
        val sections = KidCatalog.shelves.filter { channelName(it) == brand }
        val tabs = titleRow()
        body.addView(tabs)
        val grid = column()
        body.addView(grid)
        fun display(movies: Boolean) {
            job?.cancel()
            nextChunk = null
            channelMovies = movies
            for (i in 0 until tabs.childCount) tabs.getChildAt(i).isSelected = tabs.getChildAt(i).tag == movies
            val items = catalog.filter { title -> title.shelf.movie == movies &&
                (channelName(title.shelf) == brand || title.channels.any { channelGroup(it) == brand }) }.associateBy { it.key }.toMutableMap()
            val pages = sections.filter { it.movie == movies && it.ids.isNotEmpty() }.associateWith { 1 }.toMutableMap()
            var limit = 48
            fun draw() {
                val focused = grid.findFocus()?.tag
                grid.removeAllViews()
                titleGrid(grid, items.values.sortedWith(KidCatalog.newestFirst).take(limit))
                if (focused != null) grid.findViewWithTag<View>(focused)?.requestFocus()
                if (items.size > limit) onScrollEnd { limit += 48; draw() }
                else if (pages.isNotEmpty()) onScrollEnd {
                    job = viewLifecycleOwner.lifecycleScope.launch {
                        var failed = false
                        for ((section, n) in pages.toMap()) {
                            try {
                                val result = KidCatalog.page(section, "", n)
                                result.titles.filterNot { hidden.contains(it.key) }.forEach { items[it.key] = it }
                                if (result.more) pages[section] = n + 1 else pages.remove(section)
                            } catch (e: CancellationException) { throw e }
                            catch (e: Exception) { failed = true }
                        }
                        status.text = if (failed) "$brand · Some titles could not load" else brand
                        if (!failed) { limit += 48; draw() }
                    }
                }
                if (items.isEmpty() && pages.isEmpty()) grid.addView(label("No visible titles", 16f))
            }
            draw()
        }
        val types = (sections.map { it.movie } + catalog.filter { t -> t.channels.any { channelGroup(it) == brand } }.map { it.shelf.movie }).distinct().sorted()
        types.forEach { movie ->
            tabs.addView(button(if (movie) "Movies" else "TV Shows") { display(movie) }.apply {
                tag = movie
                background = StateListDrawable().apply {
                    addState(intArrayOf(android.R.attr.state_focused), tile(mint))
                    addState(intArrayOf(android.R.attr.state_selected), tile(Color.rgb(34, 114, 109)))
                    addState(intArrayOf(), tile(ink))
                }
                isSelected = movie == channelMovies
            })
        }
        display(if (channelMovies in types) channelMovies else types.first())
    }

    private fun channelCards(catalog: List<KidTitle>) {
        // The first title for each brand is its newest visible release.
        val newest = mutableMapOf<String, KidTitle>()
        for (title in catalog) {
            for (brand in title.channels.map(::channelGroup) + channelName(title.shelf)) newest.getOrPut(brand) { title }
        }
        val brands = KidCatalog.shelves.map(::channelName).distinct().sortedWith(
            compareByDescending<String> { it == "PBS KIDS" }.thenByDescending { newest[it]?.releaseDate.orEmpty() }.thenBy { it })
        brandGrid(brands) { brand ->
            channelMovies = false
            channel = brand
            home()
            body.requestFocus(View.FOCUS_DOWN)
        }
    }

    private val brandLogos by lazy {
        requireContext().assets.open("kidflix_brand_logos.json").bufferedReader().use { org.json.JSONObject(it.readText()) }
    }

    private fun brandGrid(names: List<String>, selectBrand: (String) -> Unit) {
        val columns = 4
        val width = gridCardWidth
        names.chunked(columns).forEach { group ->
            val row = titleRow()
            group.forEach { name ->
                val cell = column().apply {
                    isFocusable = true
                    gravity = Gravity.CENTER
                    background = focusBackground()
                    setPadding(dp(8), dp(6), dp(8), dp(6))
                    contentDescription = name
                    setOnClickListener { selectBrand(name) }
                }
                val path = brandLogos.optString(name)
                if (path.startsWith("/")) {
                    val logo = ImageView(requireContext()).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
                    cell.addView(logo, LinearLayout.LayoutParams(-1, 0, 1f))
                    artwork(logo, "https://image.tmdb.org/t/p/w300$path")
                }
                cell.addView(label(name, 15f).apply { gravity = Gravity.CENTER })
                row.addView(cell, LinearLayout.LayoutParams(dp(width - 8), dp((width - 8) * 9 / 16)).apply {
                    setMargins(dp(4), dp(4), dp(4), dp(4))
                })
            }
            body.addView(row)
        }
    }

    private val airedEpisodes get() = requireContext().getSharedPreferences("kidflix_last_aired", Context.MODE_PRIVATE)

    private fun rememberLastAired(id: String, episodeId: Int) {
        airedEpisodes.edit().putInt(id, episodeId)
            .putLong("checked/$id", System.currentTimeMillis()).apply()
    }

    private suspend fun continueWatching(section: LinearLayout, again: LinearLayout, catalog: Map<String, KidTitle>) {
        val db = AppDatabase.getInstance(requireContext())
        val movies = db.movieDao().getWatchingMovies().first().filter {
            !it.isWatched && (it.watchHistory?.lastPlaybackPositionMillis ?: 0L) > 0L
        }
        val episodes = withContext(Dispatchers.IO) { db.episodeDao().getPlaybackHistory() }
        val completed = mutableListOf<KidTitle>()
        for (movie in withContext(Dispatchers.IO) { db.movieDao().getAll() }.filter { it.isWatched }) {
            if (hidden.contains("movie/${movie.id}")) continue
            val title = catalog["movie/${movie.id}"] ?: try {
                movie.id.toIntOrNull()?.let { KidCatalog.movie(it, null) }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { null }
            if (title != null) completed.add(title)
        }
        val watching = mutableListOf<Pair<KidTitle, Long>>()
        for (movie in movies) {
            val title = catalog["movie/${movie.id}"] ?: try {
                movie.id.toIntOrNull()?.let { KidCatalog.movie(it, null) }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { null }
            if (title != null) watching.add(title to (movie.watchHistory?.lastEngagementTimeUtcMillis ?: 0L))
        }
        for ((id, history) in episodes.groupBy { it.tvShow?.id }) {
            if (id == null || hidden.contains("tv/$id")) continue
            val title = catalog["tv/$id"] ?: try {
                id.toIntOrNull()?.let { KidCatalog.show(it) }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { null }
            if (title == null) continue
            val lastPlayed = history.maxOf { maxOf(it.watchHistory?.lastEngagementTimeUtcMillis ?: 0L, it.watchedDate?.timeInMillis ?: 0L) }
            if (history.any { !it.isWatched && it.watchHistory != null }) {
                watching.add(title to lastPlayed)
                continue
            }
            var latest = airedEpisodes.getInt(id, 0)
            if (latest == 0 || System.currentTimeMillis() - airedEpisodes.getLong("checked/$id", 0L) >= 86400000L) {
                try {
                    latest = TMDb3.TvSeries.details(title.id).lastEpisodeToAir?.id ?: 0
                    if (latest != 0) rememberLastAired(id, latest)
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { if (latest == 0) continue }
            }
            if (latest != 0 && history.none { it.id == latest.toString() && it.isWatched }) watching.add(title to lastPlayed)
            else if (latest != 0) completed.add(title)
        }
        val visible = watching.sortedByDescending { it.second }.map { it.first }.filterNot { hidden.contains(it.key) }
        val repeats = sorted(completed.filterNot { hidden.contains(it.key) }, "Most Popular")
        if (repeats.isNotEmpty()) {
            again.addView(label("Watch Again", 20f))
            val row = titleRow()
            repeats.take(20).forEach { row.addView(card(it), dp(cardWidth), -2) }
            row.addView(button("More") { collectionPage("Watch Again", repeats) }, dp(cardWidth - 8), dp(cardHeight))
            again.addView(HorizontalScrollView(requireContext()).apply { addView(row) })
        }
        if (visible.isEmpty()) return
        section.addView(label("Continue Watching", 20f).apply { setTypeface(null, Typeface.BOLD) })
        val row = titleRow()
        visible.forEach { row.addView(card(it), dp(cardWidth), ViewGroup.LayoutParams.WRAP_CONTENT) }
        section.addView(HorizontalScrollView(requireContext()).apply { addView(row) })
        section.visibility = View.VISIBLE
    }

    private fun input(label: String, value: String, save: (String) -> Unit) {
        val field = EditText(requireContext()).apply { setSingleLine(); setText(value) }
        AlertDialog.Builder(requireContext()).setTitle(label).setView(field)
            .setNegativeButton("Cancel",null).setPositiveButton("OK") { _,_ -> save(field.text.toString().trim()) }.show()
    }
    private fun settings(n: Int) {
        if (n == 0) {
            val items = hidden.all.entries.sortedBy { it.value.toString() }
            if (items.isEmpty()) Toast.makeText(requireContext(),"No hidden titles",Toast.LENGTH_SHORT).show()
            else AlertDialog.Builder(requireContext()).setTitle("Select a title to restore")
                .setItems(items.map { it.value.toString() }.toTypedArray()) { _, i ->
                    hidden.edit().remove(items[i].key).apply()
                    if (shelf != null || query.isNotEmpty()) open(shelf,query) else home()
                }.show()
        } else input("TMDb API key","") { UserPreferences.tmdbApiKey = it
            if (shelf != null || query.isNotBlank()) open(shelf,query)
        }
    }
    private fun open(selection: Shelf?, term: String) {
        nextChunk = null
        status.visibility = View.VISIBLE
        pendingShelves.clear()
        job?.cancel()
        homeExpansion?.cancel()
        scroll.scrollTo(0, 0)
        shelf = selection
        query = term
        browseBack.isEnabled = true
        page = 0
        more = false
        titles.clear()
        titles.addAll(KidCatalog.catalog.filter { (selection == null || it.belongsTo(selection)) && it.name.contains(term,true) })
        if (selection != null && selection.ids.isEmpty()) {
            page = 1
            render()
        } else {
            load(debounce = term.isNotBlank())
        }
    }
    private fun load(debounce: Boolean = false) {
        job?.cancel()
        nextChunk = null
        if (page == 0) render()
        if (UserPreferences.tmdbApiKey.isBlank() && BuildConfig.TMDB_API_KEY in listOf("null","")) {
            status.text = "Add your TMDb API key in Settings to load titles."
            return
        }
        if (titles.isEmpty() && page == 0) status.text = "Loading…"
        job = viewLifecycleOwner.lifecycleScope.launch {
            try {
                if (debounce) delay(300)
                val result = KidCatalog.page(shelf,query,page + 1)
                titles.addAll(result.titles)
                page++
                more = result.more
                render()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                status.text = "Couldn’t load titles. Check the connection and TMDb key."
                body.addView(button("Retry") { load() })
            }
        }
    }
    private fun render() {
        val focused = body.findFocus()?.tag as? KidTitle
        val visible = titles.distinctBy { it.key }.filterNot { hidden.contains(it.key) }.sortedWith(KidCatalog.newestFirst)
        status.text = (shelf?.label ?: "Search · $query") + if (visible.isEmpty() && page > 0) " · No matching titles on this page" else ""
        var grid = body.getChildAt(0) as? LinearLayout
        if (grid == null || grid.tag != "results") {
            body.removeAllViews()
            grid = column().apply { tag = "results" }
            body.addView(grid)
        }
        while (body.childCount > 1) body.removeViewAt(body.childCount - 1)
        val existing = mutableMapOf<String, View>()
        for (i in 0 until grid.childCount) {
            val row = grid.getChildAt(i) as LinearLayout
            for (j in 0 until row.childCount) {
                val child = row.getChildAt(j)
                existing[(child.tag as KidTitle).key] = child
            }
        }
        val width = gridCardWidth
        visible.chunked(4).forEachIndexed { i, batch ->
            val row = grid.getChildAt(i) as? LinearLayout ?: titleRow().also { grid.addView(it) }
            batch.forEachIndexed { j, title ->
                val child = existing[title.key] ?: card(title, width)
                if (row.getChildAt(j) !== child) {
                    (child.parent as? ViewGroup)?.removeView(child)
                    row.addView(child, j, LinearLayout.LayoutParams(dp(width), -2))
                }
            }
            while (row.childCount > batch.size) row.removeViewAt(row.childCount - 1)
        }
        val rows = (visible.size + 3) / 4
        while (grid.childCount > rows) grid.removeViewAt(grid.childCount - 1)
        if (focused != null && body.findFocus()?.tag != focused) grid.findViewWithTag<View>(focused)?.requestFocus()
        if (more) onScrollEnd { load() }
    }

    private fun titleInitial(title: KidTitle): String {
        val first = title.name.trimStart().firstOrNull()?.uppercaseChar()
        return if (first != null && first in 'A'..'Z') first.toString() else "#"
    }

    private fun titleGrid(parent: LinearLayout, visible: List<KidTitle>, mode: String = "") {
        val columns = 4
        val width = gridCardWidth
        val groups = visible.groupBy { title ->
            when (mode) {
                "Alphabetical" -> titleInitial(title)
                "Most Recent" -> title.releaseDate.take(4).ifEmpty { "Unknown year" }
                else -> ""
            }
        }
        for ((heading, items) in groups) {
            if (heading.isNotEmpty()) parent.addView(label(heading, 18f))
            items.chunked(columns).forEach { batch ->
                val row = titleRow()
                batch.forEach { title -> row.addView(card(title, width), dp(width), -2) }
                parent.addView(row)
            }
        }
    }

    private fun artwork(image: ImageView, url: String?) {
        image.tag = url
        if (url.isNullOrBlank()) return
        val context = image.context.applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            val model: Any = try {
                KidArtwork.localCopy(context, url)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                url
            }
            if (image.tag == url) Glide.with(image).load(model).into(image)
        }
    }

    private fun titleCaption() = label("", 15f).apply {
        setTypeface(null, Typeface.BOLD)
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
        gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        setPadding(dp(4), dp(8), dp(4), dp(2))
        background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Color.TRANSPARENT, Color.BLACK))
        visibility = View.GONE
    }

    private fun card(title: KidTitle, width: Int = cardWidth): View {
        val caption = titleCaption().apply { text = title.name }
        val card = column().apply {
            tag = title
            gravity = Gravity.CENTER
            isFocusable = true
            isClickable = true
            setPadding(dp(4),dp(4),dp(4),dp(4))
            setOnFocusChangeListener { _, focused ->
                caption.visibility = if (focused) View.VISIBLE else View.GONE
                background = tile(if (focused) Color.rgb(34, 114, 109) else Color.TRANSPARENT)
            }
            setOnClickListener { select(title) }
            setOnLongClickListener {
                job?.cancel()
                hidden.edit().putString(title.key,title.name).apply()
                if (shelf == null && query.isEmpty()) home() else render()
                true
            }
        }
        val frame = FrameLayout(requireContext()).apply { background = tile(ink); clipToOutline = true }
        val image = object : ImageView(requireContext()) {
            private var requested = false
            override fun onDraw(canvas: android.graphics.Canvas) {
                super.onDraw(canvas)
                if (!requested) {
                    requested = true
                    artwork(this, KidDiscovery.artworkUrl(title.key))
                }
            }
        }.apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        frame.addView(image, -1, -1)
        frame.addView(caption, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        card.contentDescription = title.name
        card.addView(frame, dp(width - 8), dp((width - 8) * 9 / 16))
        return card
    }
    private fun select(title: KidTitle) {
        if (hidden.contains(title.key) || KidDiscovery.excluded(title.key) || KidPolicy.excluded(title.name, null, emptyList())) return
        request {
            if (title.shelf.movie) {
                val m = TMDb3.Movies.details(title.id, listOf(TMDb3.Params.AppendToResponse.Movie.RELEASES_DATES))
                val db = AppDatabase.getInstance(requireContext())
                withContext(Dispatchers.IO) {
                    db.movieDao().save(Movie(id=m.id.toString(), title=m.title, overview=m.overview, released=m.releaseDate,
                        poster=m.posterPath?.w500, banner=m.backdropPath?.w500, imdbId=m.imdbId))
                }
                currentMovie = title to m
                moviePage(title, m)
            } else {
                val tv = TMDb3.TvSeries.details(title.id, listOf(TMDb3.Params.AppendToResponse.Tv.EXTERNAL_IDS, TMDb3.Params.AppendToResponse.Tv.CONTENT_RATING))
                val db = AppDatabase.getInstance(requireContext())
                withContext(Dispatchers.IO) {
                    db.tvShowDao().save(TvShow(id=tv.id.toString(), title=tv.name, overview=tv.overview, released=tv.firstAirDate,
                        poster=tv.posterPath?.w500, banner=tv.backdropPath?.w500, imdbId=tv.externalIds?.imdbId))
                }
                tv.lastEpisodeToAir?.let { latest -> rememberLastAired(tv.id.toString(), latest.id) }
                seasonNumber = 0
                currentShow = title to tv
                showPage(title, tv)
            }
        }
    }
    private fun request(action: suspend () -> Unit) {
        job?.cancel()
        job = viewLifecycleOwner.lifecycleScope.launch {
            try { action() } catch (e: CancellationException) { throw e }
            catch (e: Exception) { (showStatus ?: status).text = "Couldn’t load this title. Select it to retry." }
        }
    }
    private fun label(value: String, size: Float) = TextView(requireContext()).apply {
        text = value
        textSize = size
        setTextColor(Color.WHITE)
    }

    private fun hero(name: String, backdrop: String?): Pair<FrameLayout, LinearLayout> {
        val frame = requireView() as FrameLayout
        browseFocus = frame.findFocus()
        frame.getChildAt(0).visibility = View.GONE
        browseBack.isEnabled = true
        val layer = FrameLayout(requireContext()).apply { setBackgroundColor(ink) }
        frame.addView(layer)
        val hero = FrameLayout(requireContext())
        layer.addView(hero)
        val artwork = ImageView(requireContext()).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        hero.addView(artwork, -1, -1)
        val artUrl = if (backdrop?.startsWith("/") == true) "https://image.tmdb.org/t/p/original$backdrop" else backdrop
        this.artwork(artwork, artUrl)
        hero.addView(View(requireContext()).apply {
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Color.argb(235,18,33,54), Color.argb(175,18,33,54), Color.TRANSPARENT))
        }, -1, -1)
        val info = column().apply { setPadding(dp(40), 0, dp(20), dp(24)) }
        hero.addView(info, FrameLayout.LayoutParams(dp(420), -2, Gravity.BOTTOM or Gravity.START))
        info.addView(label(name, 36f).apply { setTypeface(null, Typeface.BOLD) })
        return layer to info
    }

    private fun moviePage(title: KidTitle, movie: TMDb3.Movie.Detail) {
        val (_, info) = hero(movie.title, movie.backdropPath ?: movie.posterPath)
        val releases = movie.releaseDates?.results.orEmpty().filter { it.iso3166 == "US" }
            .flatMap { it.releaseDates }.filter { !it.certification.isNullOrBlank() }
        val rating = (releases.firstOrNull { it.type == TMDb3.Movie.ReleaseType.THEATRICAL }
            ?: releases.firstOrNull())?.certification ?: "US rating unavailable"
        info.addView(label(listOfNotNull(movie.releaseDate?.take(4)?.ifBlank { null }, rating).joinToString(" · "), 15f))
        info.addView(label(movie.overview.orEmpty(), 16f).apply { maxLines = 5 })
        val notice = label("", 14f)
        showStatus = notice
        info.addView(notice)
        val type = Video.Type.Movie(movie.id.toString(), movie.title, movie.releaseDate.orEmpty(),
            movie.posterPath?.w500.orEmpty(), movie.imdbId)
        val actions = LinearLayout(requireContext())
        info.addView(actions)
        val primary = button("Play") { play(title, type) }
        actions.addView(primary)
        actions.addView(button("Restart") { play(title, type, true) })
        primary.requestFocus()
        request {
            val db = AppDatabase.getInstance(requireContext())
            val progress = withContext(Dispatchers.IO) { db.movieDao().getById(type.id)?.watchHistory }
            if ((progress?.lastPlaybackPositionMillis ?: 0L) > 0L) primary.text = "Continue"
        }
    }

    private fun showPage(title: KidTitle, tv: TMDb3.Tv.Detail) {
        val (layer, info) = hero(tv.name, tv.backdropPath ?: tv.posterPath)
        val hero = layer.getChildAt(0)
        val available = tv.seasons.filter { it.seasonNumber > 0 }.sortedBy { it.seasonNumber }
        val rating = tv.contentRatings?.results.orEmpty()
            .firstOrNull { it.iso3166 == "US" && it.rating.isNotBlank() }?.rating ?: "US rating unavailable"
        val seasonCount = if (available.size == 1) "1 Season" else "${available.size} Seasons"
        info.addView(label(listOfNotNull(tv.firstAirDate?.take(4)?.ifBlank { null }, seasonCount, rating).joinToString(" · "), 15f))
        val episodeTitle = label("", 21f)
        val synopsis = label(tv.overview, 16f).apply { maxLines = 4 }
        val heroStatus = label("", 14f)
        info.addView(episodeTitle)
        info.addView(synopsis)
        info.addView(heroStatus)
        val primary = button("Play episode") {}
        val actions = LinearLayout(requireContext())
        info.addView(actions)
        actions.addView(primary)
        val restart = button("Restart") {}
        actions.addView(restart)
        val browse = button("Episodes") {}
        info.addView(browse, -2, -2)

        val browser = column().apply {
            visibility = View.GONE
            setPadding(dp(30), dp(16), dp(30), dp(10))
        }
        layer.addView(browser)
        browser.addView(label(tv.name, 24f))
        val notice = label("Episodes", 16f)
        browser.addView(notice)
        val panes = LinearLayout(requireContext())
        browser.addView(panes, -1, -1)
        val seasons = column()
        val episodes = column().apply { setPadding(dp(12), 0, 0, 0) }
        panes.addView(ScrollView(requireContext()).apply { addView(seasons) }, dp(165), -1)
        val episodeScroll = ScrollView(requireContext()).apply { addView(episodes) }
        panes.addView(episodeScroll, LinearLayout.LayoutParams(0, -1, 1f))
        val series = Video.Type.Episode.TvShow(tv.id.toString(), tv.name, tv.posterPath?.w500,
            tv.backdropPath?.w500, tv.firstAirDate, tv.externalIds?.imdbId)
        val cache = mutableMapOf<Int, List<TMDb3.Episode>>()
        suspend fun episodesFor(season: TMDb3.Season): List<TMDb3.Episode> =
            cache[season.seasonNumber] ?: TMDb3.TvSeasons.details(tv.id, season.seasonNumber)
                .episodes.orEmpty().sortedBy { it.episodeNumber }.also { cache[season.seasonNumber] = it }

        fun startEpisode(season: TMDb3.Season, episode: TMDb3.Episode, restart: Boolean = false) {
            seasonNumber = season.seasonNumber
            play(title, Video.Type.Episode(episode.id.toString(), episode.episodeNumber, episode.name,
                episode.stillPath?.w500, episode.overview, series, Video.Type.Episode.Season(season.seasonNumber, season.name)), restart)
        }

        fun loadSeason(season: TMDb3.Season) {
            for (i in available.indices) (seasons.getChildAt(i) as? LinearLayout)?.getChildAt(1)?.isActivated = available[i] == season
            if (seasonNumber == season.seasonNumber && episodes.childCount > 0) return
            seasonNumber = season.seasonNumber
            episodes.removeAllViews()
            episodeScroll.scrollTo(0, 0)
            notice.text = "${season.name} · Loading episodes…"
            request {
                val list = episodesFor(season)
                notice.text = "${season.name} · ${list.size} episodes"
                val stillCounts = list.mapNotNull { it.stillPath }.groupingBy { it }.eachCount()
                val missing = mutableListOf<Pair<TMDb3.Episode, ImageView>>()
                for (episode in list) {
                    val row = LinearLayout(requireContext()).apply {
                        isFocusable = true
                        gravity = Gravity.CENTER_VERTICAL
                        background = StateListDrawable().apply {
                            addState(intArrayOf(android.R.attr.state_focused), tile(Color.rgb(34, 114, 109)))
                            addState(intArrayOf(), tile(ink))
                        }
                        setPadding(dp(6), dp(4), dp(6), dp(4))
                    }
                    val still = ImageView(requireContext()).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
                    val preview = FrameLayout(requireContext())
                    preview.addView(label("S${season.seasonNumber} · E${episode.episodeNumber}", 17f).apply { gravity = Gravity.CENTER })
                    preview.addView(still)
                    row.addView(preview, dp(142), dp(80))
                    val path = episode.stillPath?.takeIf { stillCounts[it] == 1 && it != tv.backdropPath && it != tv.posterPath && it != season.posterPath }
                    val previewUrl = path?.w500 ?: EpisodeArtwork.image(tv.id, episode.name)
                    if (previewUrl == null) missing.add(episode to still) else artwork(still, previewUrl)
                    val summary = column().apply { setPadding(dp(12), 0, 0, 0) }
                    row.addView(summary)
                    summary.addView(label("${episode.episodeNumber}. ${episode.name.orEmpty()}", 17f))
                    summary.addView(label(episode.overview.orEmpty(), 14f))
                    row.setOnClickListener { startEpisode(season, episode) }
                    episodes.addView(row)
                }
                if (missing.isNotEmpty()) {
                    val images = EpisodeArtwork.lookup(tv.externalIds?.tvdbId, tv.externalIds?.imdbId)
                    for ((episode, image) in missing) artwork(image, images["${season.seasonNumber}/${EpisodeArtwork.key(episode.name)}"])
                }
            }
        }
        val tabs = available.map { season ->
            val entry = LinearLayout(requireContext()).apply { gravity = Gravity.CENTER_VERTICAL }
            val poster = ImageView(requireContext()).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
            entry.addView(poster, dp(32), dp(48))
            artwork(poster, (season.posterPath ?: tv.posterPath)?.w500)
            seasons.addView(entry)
            button(season.name) { loadSeason(season) }.apply {
                background = StateListDrawable().apply {
                    addState(intArrayOf(android.R.attr.state_focused), tile(mint))
                    addState(intArrayOf(android.R.attr.state_activated), tile(Color.rgb(34, 114, 109)))
                    addState(intArrayOf(), tile(ink))
                }
                setOnFocusChangeListener { _, focused ->
                    if (focused) loadSeason(season)
                }
                setOnHoverListener { _, event ->
                    if (event.action == android.view.MotionEvent.ACTION_HOVER_ENTER) requestFocusFromTouch()
                    false
                }
                entry.addView(this, LinearLayout.LayoutParams(0, -2, 1f))
            }
        }

        fun openEpisodes() {
            if (tabs.isEmpty() || browser.visibility == View.VISIBLE) return
            job?.cancel()
            episodes.removeAllViews()
            hero.visibility = View.GONE
            browser.visibility = View.VISIBLE
            showStatus = notice
            val index = available.indexOfFirst { it.seasonNumber == seasonNumber }.coerceAtLeast(0)
            tabs[index].requestFocus()
        }

        fun openHero() {
            returnToHero = null
            browser.visibility = View.GONE
            hero.visibility = View.VISIBLE
            showStatus = heroStatus
            primary.requestFocus()
            restart.isEnabled = false
            primary.text = "Play episode"
            primary.setOnClickListener { openHero() }
            heroStatus.text = "Loading episode…"
            request {
                val db = AppDatabase.getInstance(requireContext())
                val (lastId, history) = withContext(Dispatchers.IO) {
                    db.tvShowDao().getById(tv.id.toString())?.lastPlayedEpisodeId to
                        db.episodeDao().getByTvShowId(tv.id.toString()).associateBy { it.id }
                }
                val anchor = history[lastId] ?: history.values.maxByOrNull {
                    maxOf(it.watchHistory?.lastEngagementTimeUtcMillis ?: 0L, it.watchedDate?.timeInMillis ?: 0L)
                }?.takeIf { it.isWatched || it.watchHistory != null }
                var passedAnchor = anchor == null
                var first: Pair<TMDb3.Season, TMDb3.Episode>? = null
                var target: Pair<TMDb3.Season, TMDb3.Episode>? = null
                for (season in available) {
                    for (episode in episodesFor(season)) {
                        if (first == null) first = season to episode
                        if (episode.id.toString() == anchor?.id) passedAnchor = true
                        if (passedAnchor && history[episode.id.toString()]?.isWatched != true) {
                            target = season to episode
                            break
                        }
                    }
                    if (target != null) break
                }
                val choice = target ?: first
                if (choice == null) { heroStatus.text = "No episodes available"; return@request }
                val (season, episode) = choice
                val progress = history[episode.id.toString()]?.watchHistory
                val resume = (progress?.lastPlaybackPositionMillis ?: 0L) > 0 && target != null
                seasonNumber = season.seasonNumber
                episodeTitle.text = "S${season.seasonNumber} E${episode.episodeNumber} · ${episode.name.orEmpty()}"
                synopsis.text = episode.overview?.takeIf { it.isNotBlank() } ?: tv.overview
                val remaining = ((progress?.durationMillis ?: 0) - (progress?.lastPlaybackPositionMillis ?: 0))
                heroStatus.text = if (resume && remaining > 0) "${(remaining + 59999) / 60000} min remaining" else ""
                primary.text = when {
                    resume -> "Continue"
                    target == null -> "Watch again"
                    anchor != null -> "Play next episode"
                    else -> "Play first episode"
                }
                primary.setOnClickListener { startEpisode(season, episode) }
                restart.isEnabled = true
                restart.setOnClickListener { startEpisode(season, episode, true) }
            }
        }

        fun enterBrowser() {
            openEpisodes()
            if (browser.visibility == View.VISIBLE) returnToHero = ::openHero
        }
        browse.setOnClickListener { enterBrowser() }
        primary.setOnKeyListener { _, key, event ->
            if (key == android.view.KeyEvent.KEYCODE_DPAD_DOWN && event.action == android.view.KeyEvent.ACTION_DOWN) {
                enterBrowser()
                true
            } else false
        }
        tabs.firstOrNull()?.setOnKeyListener { _, key, event ->
            if (key == android.view.KeyEvent.KEYCODE_DPAD_UP && event.action == android.view.KeyEvent.ACTION_DOWN) {
                openHero()
                true
            } else false
        }
        openHero()
    }

    private fun play(title: KidTitle, type: Video.Type, restart: Boolean = false) {
        if (hidden.contains(title.key)) return
        request {
            val provider = requireNotNull(UserPreferences.currentProvider)
            val id = if (type is Video.Type.Episode) type.id else title.id.toString()
            (showStatus ?: status).text = "Finding a playable source for ${title.name}…"
            val discovery = ServerAvailability.prefetch(provider, id, type, refresh = true)
            val first = discovery.first { it.finished || it.servers.isNotEmpty() }
            val server = if (type is Video.Type.Episode && type.tvShow.id in setOf("888", "10926")) {
                // Give the English edition time to buffer if a dubbed source answers first.
                val result = withTimeoutOrNull(15_000L) {
                    discovery.first { it.finished || it.servers.any { s -> s.name == "Internet Archive (English)" } }
                } ?: discovery.value
                result.servers.firstOrNull { it.name == "Internet Archive (English)" }
                    ?: result.servers.firstOrNull()
            } else first.servers.firstOrNull()
            if (server == null) {
                (showStatus ?: status).text = "No playable source for ${title.name}. Select the title to try again."
                return@request
            }
            if (hidden.contains(title.key)) return@request
            val args = Bundle().apply {
                putString("id", id)
                putString("title", title.name)
                putString("subtitle", if (type is Video.Type.Episode) "S${type.season.number} E${type.number} · ${type.title.orEmpty()}" else "")
                putBoolean("restartFromBeginning", restart)
                putString("preferredServerName", server.name)
                putParcelable("videoType", type)
            }
            findNavController().navigate(R.id.player, args)
        }
    }
}
