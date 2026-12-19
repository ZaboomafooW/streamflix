package com.streamflixreborn.streamflix.kids

import android.widget.*
import kotlinx.coroutines.flow.first
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.core.view.doOnNextLayout
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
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
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import com.bumptech.glide.Glide
import com.streamflixreborn.streamflix.utils.AudioEvidence
import com.streamflixreborn.streamflix.R
import com.streamflixreborn.streamflix.models.Movie
import com.streamflixreborn.streamflix.models.TvShow
import com.streamflixreborn.streamflix.models.Video
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.streamflixreborn.streamflix.utils.TMDb3
import com.streamflixreborn.streamflix.utils.TMDb3.w500
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.isActive
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class KidFlixFragment : Fragment() {
    private val model by lazy { androidx.lifecycle.ViewModelProvider(this)[KidFlixViewModel::class.java] }
    private lateinit var body: LinearLayout
    private lateinit var status: TextView
    private var job: Job? = null
    private val cardWidth get() = ((resources.configuration.screenWidthDp - KidNavigationRail.WIDTH - 28) / 3.75f).toInt().coerceAtLeast(100)
    private val gridCardWidth get() = (resources.configuration.screenWidthDp - KidNavigationRail.WIDTH - 28) / 4
    private val cardHeight get() = (cardWidth - 8) * 9 / 16
    private fun dp(n: Int) = (resources.displayMetrics.density * n).toInt()
    private fun column() = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }
    private val ink = Color.rgb(18, 33, 54)
    private val mint = Color.rgb(139, 240, 205)

    private fun tile(color: Int) = GradientDrawable().apply {
        cornerRadius = dp(8).toFloat()
        setColor(color)
    }

    private fun cardOutline() = StateListDrawable().apply {
        val edge = tile(Color.TRANSPARENT).apply { setStroke(dp(6), Color.rgb(13, 24, 48)) }
        val bright = tile(Color.TRANSPARENT).apply { setStroke(dp(3), Color.rgb(255, 211, 57)) }
        addState(intArrayOf(android.R.attr.state_focused), android.graphics.drawable.LayerDrawable(arrayOf(edge, bright)))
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
        val shell = object : FrameLayout(requireContext()) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.action == KeyEvent.ACTION_DOWN && !rail.hasFocus()) {
                    val current = findFocus()
                    if (current != null && routeDirection(current, event)) return true
                }
                return super.dispatchKeyEvent(event)
            }
        }.apply { setBackgroundColor(Color.rgb(19, 38, 66)) }
        stage = FrameLayout(requireContext())
        stage.isFocusableInTouchMode = true
        shell.addView(stage, FrameLayout.LayoutParams(-1, -1).apply { leftMargin = dp(KidNavigationRail.WIDTH) })
        rail = KidNavigationRail(requireContext(), destinations, ::chooseDestination, ::leaveRail)
        shell.addView(rail.scrim, FrameLayout.LayoutParams(-1, -1).apply { leftMargin = dp(KidNavigationRail.WIDTH) })
        shell.addView(rail, dp(KidNavigationRail.EXPANDED_WIDTH), -1)
        val content = column().apply { setPadding(dp(14), 0, 0, 0) }
        searchField = EditText(requireContext()).apply {
            setSingleLine()
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
            setOnEditorActionListener { field, action, event ->
                val submit = action == android.view.inputmethod.EditorInfo.IME_ACTION_DONE ||
                    action == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH ||
                    (event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
                if (submit) {
                    val keyboard = field.context.getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
                    keyboard.hideSoftInputFromWindow(field.windowToken, 0)
                    body.post {
                        val first = body.getFocusables(View.FOCUS_FORWARD).firstOrNull { it.tag is KidTitle }
                        (first ?: destinations[Destination.SEARCH])?.requestFocus()
                    }
                }
                submit
            }
            hint = "Search KidFlix"
            setTextColor(Color.WHITE)
            setHintTextColor(Color.LTGRAY)
            setText(model.query)
            doAfterTextChanged {
                if (!resettingSearch) {
                    val term = it.toString().trim()
                    if (term.equals(model.query, ignoreCase = true)) return@doAfterTextChanged
                    if (term.length >= 3) open(null, term) else {
                        job?.cancel()
                        model.search(null, term)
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
        content.addView(body, remainingSpace())
        stage.addView(content)
        return FrameLayout(requireContext()).apply { addView(shell) }
    }

    private data class SectionView(val views: List<View>, val sort: String, val focused: View?, val title: KidTitle?, val query: String, val caption: String)
    private var restoredFocus: View? = null
    private var pendingGridFocus = false
    private var afterSplash: (() -> Unit)? = null
    private var startup: Job? = null
    private val sections = mutableMapOf<Destination, SectionView>()
    private var sectionPages: KidFlixViewModel.BrowsePages? = null
    private var catalogNavigation: Job? = null
    private var titleMenuFocus: TitleMenuFocus? = null
    private fun navigate(entry: Destination) {
        titleMenuFocus = null
        val previous = model.destination
        if (!model.canGoBack && !detailOpen && previous == entry && model.pages != null) {
            destinations[entry]?.requestFocus()
            return
        }
        if (entry != previous) rememberSection()
        model.navigate(entry)
        catalogNavigation?.cancel()
        if (entry == Destination.HOME || !model.hasNewCatalog()) {
            home()
            return
        }
        catalogNavigation = viewLifecycleOwner.lifecycleScope.launch {
            try {
                model.awaitCatalog()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                android.util.Log.w("KidFlix", "Could not adopt catalog update", error)
            }
            if (isActive && model.destination == entry) home()
        }
    }
    private fun rememberSection() {
        if (sectionPages !== model.pages || model.channel != null || model.collection != null || model.shelf != null) return
        if (body.childCount == 0 && model.destination != Destination.SEARCH) return
        val focus = body.findFocus() ?: restoredFocus ?: previousContent
        sections[model.destination] = SectionView((0 until body.childCount).map(body::getChildAt),
            model.sort, focus, focus?.tag as? KidTitle, model.query, status.text.toString())
    }
    private fun focusContent() {
        val saved = restoredFocus
        restoredFocus = null
        if (saved != null && saved.isAttachedToWindow && saved.requestFocus()) return
        if (model.destination in listOf(Destination.SHOWS, Destination.MOVIES) || model.channel != null || model.collection != null) {
            pendingGridFocus = true
            body.findViewWithTag<RecyclerView>("titleGrid")?.let(::focusFirstTitle)
            return
        }
        if (model.destination == Destination.HOME && model.collection == null && body.findViewWithTag<View>("featured") != null) body.findViewWithTag<View>("featured").requestFocus()
        else if (model.destination == Destination.SEARCH) searchField.requestFocus()
        else body.post { body.requestFocus(View.FOCUS_FORWARD) }
    }
    private fun focusFirstTitle(grid: RecyclerView) {
        if (!pendingGridFocus) return
        grid.post {
            if (!grid.isAttachedToWindow || !pendingGridFocus || rail.hasFocus()) return@post
            pendingGridFocus = false
            val adapter = grid.adapter ?: return@post
            val first = (0 until adapter.itemCount).firstOrNull { adapter.getItemViewType(it) == 0 }
            if (first == null) body.findViewWithTag<View>("sortTabs")?.requestFocus(View.FOCUS_FORWARD)
            else focusItem(grid, first)
        }
    }
    private lateinit var searchField: EditText
    private var resettingSearch = false
    private val destinations = mutableMapOf<Destination, View>()
    private lateinit var stage: FrameLayout
    private lateinit var rail: KidNavigationRail
    private var previousContent: View? = null

    private fun chooseDestination(entry: Destination) {
        val wasDetail = detailOpen
        if (wasDetail) {
            closeDetailPage()
            browseFocus = null
        }
        val samePage = !wasDetail && entry == model.destination && !model.canGoBack
        if (!samePage) {
            navigate(entry)
            previousContent = null
        }
        leaveRail()
    }

    private fun leaveRail() {
        val previous = previousContent
        previousContent = null
        if (previous?.isShown == true && previous.isAttachedToWindow && previous.requestFocus()) return
        focusContent()
        if (rail.hasFocus()) stage.requestFocus()
    }
    private fun remainingSpace() = LinearLayout.LayoutParams(-1, 0, 1f)

    private var homeExpansion: Job? = null
    private var showStatus: TextView? = null
    private var returnToHero: (() -> Unit)? = null
    private var browseFocus: View? = null
    private lateinit var browseBack: OnBackPressedCallback

    private val detailOpen get() = model.detail.value is KidDetail.Film || model.detail.value is KidDetail.Series

    private val browseFocusListener = android.view.ViewTreeObserver.OnGlobalFocusChangeListener { old, current ->
        val previousStrip = old?.parent as? HomeStrip
        val currentStrip = current?.parent as? HomeStrip
        if (previousStrip !== currentStrip) {
            previousStrip?.trackFocus(false)
            currentStrip?.trackFocus(true)
        }
        val inside = current != null && current in destinations.values
        if (inside && !rail.expanded && old?.isShown == true && old !in destinations.values) previousContent = old.takeUnless { it.tag == "startup" }
        rail.expand(inside)

        browseBack.isEnabled = busyPanel != null || inside || detailOpen || model.canGoBack || body.hasFocus()
    }

    override fun onViewCreated(view: View, state: Bundle?) {
        browseBack = object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() {
                if (busyPanel != null) {
                    if (openingTitle) model.closeDetail() else job?.cancel()
                    hideBusy()
                    return
                }
                if (rail.expanded) { leaveRail(); return }
                if (!detailOpen) {
                    if (model.canGoBack) navigate(model.destination)
                    else if (!body.hasFocus()) navigate(Destination.HOME)
                    destinations[model.destination]?.requestFocus()
                    return
                }
                returnToHero?.let { it(); return }
                closeDetailPage()
                browseFocus?.requestFocus()
                browseFocus = null
                isEnabled = model.canGoBack || body.hasFocus()
            }
        }
        view.viewTreeObserver.addOnGlobalFocusChangeListener(browseFocusListener)
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner,browseBack)
        browseBack.isEnabled = model.canGoBack
        model.searchResults.observe(viewLifecycleOwner) {
            if (model.shelf != null || model.query.length >= 3) render()
        }
        val name = model.collection
        if (name != null) collectionPage(name, model.collectionItems)
        else if (model.shelf == null && model.query.length < 3) home()
        if (!detailOpen && startup?.isActive != true) focusContent()
        model.detail.observe(viewLifecycleOwner) { detail ->
            if (detail != null && openingTitle) hideBusy()
            when (detail) {
                is KidDetail.Film -> moviePage(detail.title, detail.movie)
                is KidDetail.Series -> showPage(detail.title, detail.show)
                KidDetail.Failed -> Toast.makeText(requireContext(), "Couldn’t open this title. Select it to retry.", Toast.LENGTH_LONG).show()
                null -> Unit
            }
        }
    }
    override fun onDestroyView() {
        view?.viewTreeObserver?.removeOnGlobalFocusChangeListener(browseFocusListener)
        if (openingTitle) model.closeDetail()
        hideBusy(false)
        job?.cancel()
        showStatus = null
        browseFocus = null
        returnToHero = null
        previousContent = null
        rail.dispose()
        destinations.clear()
        homeExpansion?.cancel()
        sections.clear()
        restoredFocus = null
        titleMenuFocus = null
        afterSplash = null
        sectionPages = null
        undoBar = null
        super.onDestroyView()
    }
    private var brands: KidFlixViewModel.Brands? = null
    private suspend fun awaitHeroFrame(frame: ViewGroup) {
        val ready = kotlinx.coroutines.CompletableDeferred<Unit>()
        val observer = frame.viewTreeObserver
        val listener = android.view.ViewTreeObserver.OnPreDrawListener {
            val panel = frame.findViewWithTag<View>("featured")
            if (panel != null && panel.isLaidOut && (-1..1).all {
                    panel.findViewWithTag<ImageView>("hero:$it")?.drawable != null
                }) ready.complete(Unit)
            true
        }
        observer.addOnPreDrawListener(listener)
        try {
            val drawn = kotlinx.coroutines.withTimeoutOrNull(5000L) { ready.await() }
            if (drawn == null) {
                android.util.Log.w("KidFlix", "Hero frame timed out, continuing with title fallback")
            }
            else android.util.Log.i("KidFlix", "Hero and previews ready")
        } finally {
            if (observer.isAlive) observer.removeOnPreDrawListener(listener)
            else frame.viewTreeObserver.removeOnPreDrawListener(listener)
        }
    }

    private fun home() {
        if (model.pages == null) {
            if (startup?.isActive == true) return
            job?.cancel()
            val frame = requireView() as FrameLayout
            val intro = if (model.launchIntro.shouldShow()) {
                frame.findViewWithTag<KidIntro>("startup") ?: KidIntro(requireContext()).apply {
                    tag = "startup"
                    setBackgroundColor(ink)
                    isFocusable = true
                    isClickable = true
                    setOnKeyListener { _, key, _ -> key != KeyEvent.KEYCODE_BACK }
                    frame.addView(this, -1, -1)
                    requestFocus()
                }
            } else {
                body.removeAllViews()
                body.addView(label("Refreshing catalog…", 18f))
                null
            }
            android.util.Log.i("KidFlix", if (intro != null) "Startup begin" else "Refreshing home catalog")
            startup = viewLifecycleOwner.lifecycleScope.launch {
                try {
                    try {
                        model.awaitCatalog()
                    } catch (error: Exception) {
                        if (!isActive) throw error
                        android.util.Log.w("KidFlix", "Retrying local catalog preparation", error)
                        model.retryCatalog()
                        model.awaitCatalog()
                    }
                    android.util.Log.i("KidFlix", "Catalog ready")
                    home()
                    android.util.Log.i("KidFlix", "Home minimally ready")
                    if (intro != null) {
                        if (model.destination == Destination.HOME && !model.pages?.highlights.isNullOrEmpty()) {
                            awaitHeroFrame(frame)
                        }
                        intro.awaitEnd()
                        model.launchIntro.complete()
                        android.view.Choreographer.getInstance().let { clock ->
                            val nextFrame = kotlinx.coroutines.CompletableDeferred<Unit>()
                            clock.postFrameCallback { nextFrame.complete(Unit) }
                            nextFrame.await()
                        }
                    }
                } catch (error: Exception) {
                    if (error is CancellationException && !isActive) throw error
                    android.util.Log.w("KidFlix", "Catalog unavailable", error)
                    body.removeAllViews()
                    body.addView(button("Retry loading KidFlix") { model.retryCatalog(); home() })
                } finally {
                    if (intro?.parent === frame) frame.removeView(intro)
                    if (isActive) afterSplash?.invoke()
                    afterSplash = null
                    if (intro != null) android.util.Log.i("KidFlix", "Splash dismissed")
                    if (isActive && view === frame) focusContent()
                }
            }
            return
        }
        job?.cancel()
        pendingGridFocus = false
        restoredFocus = null
        model.resetBrowse()
        if (searchField.text.isNotEmpty()) {
            resettingSearch = true
            searchField.text.clear()
            resettingSearch = false
        }
        body.removeAllViews()
        destinations.forEach { (entry, item) -> item.isSelected = entry == model.destination }
        status.text = model.channel ?: model.destination.caption
        browseBack.isEnabled = model.canGoBack
        searchField.visibility = if (model.destination == Destination.SEARCH) View.VISIBLE else View.GONE
        status.visibility = if (model.destination == Destination.HOME && model.collection == null) View.GONE else View.VISIBLE
        if (sectionPages !== model.pages) {
            homeExpansion?.cancel()
            // Keep the actual Home view hierarchy across non-destructive snapshot updates.
            val home = sections[Destination.HOME]?.takeIf { model.pages != null && sectionPages != null }
            sections.clear()
            if (home != null) sections[Destination.HOME] = home
            sectionPages = model.pages
        }
        model.channel?.let {
            stage.requestFocus()
            channelPage(it)
            focusContent()
            return
        }
        sections.remove(model.destination)?.let { cached ->
            model.sort = cached.sort
            cached.views.forEach { body.addView(it) }
            status.text = cached.caption
            if (model.destination == Destination.SEARCH) {
                resettingSearch = true
                searchField.setText(cached.query)
                searchField.setSelection(cached.query.length)
                resettingSearch = false
                if (cached.query.length >= 3 && cached.views.isEmpty()) model.search(null, cached.query)
                else model.restoreQuery(cached.query)
            }
            restoredFocus = cached.focused?.takeIf { it.isAttachedToWindow && (cached.title == null || it.tag == cached.title) }
                ?: cached.title?.let { body.findViewWithTag<View>(it) }
            return
        }
        when (model.destination) {
            Destination.HOME -> renderHome()
            Destination.SHOWS, Destination.MOVIES -> {
                sortedPage(model.destination == Destination.MOVIES)
            }
            Destination.CHANNELS, Destination.APPS -> {
                job = viewLifecycleOwner.lifecycleScope.launch {
                    brands = model.pages!!.brands.await()
                    val cards = column()
                    body.addView(ScrollView(requireContext()).apply { addView(cards) }, remainingSpace())
                    if (model.destination == Destination.CHANNELS) channelCards(cards) else appCards(cards)
                    if (stage.isFocused) body.requestFocus(View.FOCUS_FORWARD)
                }
            }
            Destination.SEARCH -> Unit
            Destination.SETTINGS -> {
                body.addView(button("Age ratings") { catalogRatingSettings() })
                body.addView(button("Content types") { catalogContentSettings() })
                body.addView(button("Edit title types and tags") { findTitleForTagEdit() })
                body.addView(button("Playback diagnostics") { KidPlaybackDiagnosticsDialog.show(this) })
                body.addView(button("Hidden titles") { settings(0) })
                body.addView(button("Restore Watch rows") { restoreWatchRows() })
                body.addView(button("TMDb API key") { settings(1) })
            }
        }
    }

    private fun sortedPage(movie: Boolean, collection: List<KidTitle>? = null) {
        val tabs = titleRow(singleStep = true).apply { tag = "sortTabs" }
        val grids = FrameLayout(requireContext())
        var activeGrid: LinearLayout? = null
        var sortJob: Job? = null
        val sortPositions = mutableMapOf<String, android.os.Parcelable?>()
        var selectedLetter: String? = null
        var alphabetAction: (() -> Unit)? = null
        var alphabetCaption = "Choose letter"
        val letters = button("Choose letter") { alphabetAction?.invoke() }.apply { tag = "letters" }
        body.addView(tabs)
        body.addView(letters)
        body.addView(grids, remainingSpace())
        fun display(mode: String) {
            val shown = activeGrid
            if (shown?.tag == mode) return
            val grid = column().apply { tag = mode }
            (shown?.getChildAt(0) as? RecyclerView)?.let { sortPositions[model.sort] = it.layoutManager?.onSaveInstanceState() }
            sortJob?.cancel()
            grids.removeAllViews()
            model.sort = mode
            for (i in 0 until tabs.childCount) tabs.getChildAt(i).isSelected = tabs.getChildAt(i).tag == mode
            letters.visibility = if (mode == "Alphabetical") View.VISIBLE else View.GONE
            letters.text = alphabetCaption
            activeGrid = grid
            grids.addView(grid)
            var initial = selectedLetter.takeIf { mode == "Alphabetical" }
            sortJob = viewLifecycleOwner.lifecycleScope.launch {
                val ordered = if (collection == null) model.pages!!.tabs.getValue(movie to mode).await()
                    else withContext(Dispatchers.Default) { model.sorted(collection, mode) }
                fun draw() {
                    grid.removeAllViews()
                    val items = initial?.let { ordered.filter { title -> model.titleInitial(title) == it } } ?: ordered
                    browseGrid(grid, items, mode, if (collection == null) KidDiscovery.popular(movie) else null, initial)
                    (grid.getChildAt(0) as? RecyclerView)?.layoutManager?.onRestoreInstanceState(sortPositions.remove(mode))
                    if (initial != null && items.isEmpty()) grid.addView(label("No titles under $initial", 16f))
                }
                if (mode == "Alphabetical") alphabetAction = {
                    val options = listOf("All", "#") + ('A'..'Z').map(Char::toString)
                    AlertDialog.Builder(requireContext()).setTitle("Choose letter")
                        .setSingleChoiceItems(options.toTypedArray(), options.indexOf(initial ?: "All")) { dialog, index ->
                            dialog.dismiss()
                            initial = options[index].takeUnless { it == "All" }
                            selectedLetter = initial
                            alphabetCaption = initial ?: "Choose letter"
                            letters.text = alphabetCaption
                            draw()
                            grid.requestFocus(View.FOCUS_FORWARD)
                        }.show()
                }
                draw()
            }
        }
        for (mode in model.modes) {
            tabs.addView(button(mode) { display(mode) }.apply {
                tag = mode
                setOnFocusChangeListener { _, focused -> if (focused && model.sort != mode) display(mode) }
            })
        }
        display(model.sort)
    }

    private data class HomeShelf(val name: String, val titles: List<KidTitle>, val more: (() -> Unit)?, val logos: List<String> = emptyList()) {
        val cursor = ShelfCursor()
    }

    private class HomeStrip(context: Context) : RecyclerView(context) {
        lateinit var cursor: ShelfCursor
        var rowName: String? = null

        // Retain visited cards only for the active shelf. Release them back to
        // the shared pool on vertical navigation instead of pinning every row.
        fun trackFocus(active: Boolean) {
            setItemViewCacheSize(if (active) FeaturedTitles.ROW_SIZE else 2)
            requestLayout()
        }
    }

    private val homeRepeatGate = HomeRepeatGate()

    private fun firstGridPageSize() = 4 * ((body.height / dp((gridCardWidth - 8) * 9 / 16 + 8)) + 1)

    private fun renderHome() {
        val pages = model.pages ?: return
        val rows = mutableListOf<HomeShelf>()
        fun add(
            name: String, titles: List<KidTitle>, target: MutableList<HomeShelf> = rows,
            preview: List<KidTitle> = titles, more: () -> Unit
        ) {
            if (titles.isNotEmpty()) target.add(HomeShelf(name, preview.take(FeaturedTitles.ROW_SIZE), more.takeIf { FeaturedTitles.showMore(titles.size) }))
        }
        val recent = pages.catalog.sortedWith(KidCatalog.newestFirst)
        val previews = HomeGenrePreview(KidTitle::key).apply { reserve(recent) }
        fun addStandard(name: String, titles: List<KidTitle>, optional: Boolean = false) {
            val preview = previews.preview(titles, optional) ?: return
            add(name, titles, preview = preview) { collectionPage(name, titles) }
        }

        pages.genres["Science & Learning"]?.let { addStandard("Science & Learning", it) }
        for ((shelf, titles) in pages.shelves) addStandard(shelf.label, titles)
        add("Newest Releases", recent, preview = previews.fixed(recent)) { collectionPage("Newest Releases", recent) }
        addStandard("Family Picks", KidCatalog.curatedPicks(pages.catalog))
        for ((name, titles) in pages.genres) {
            if (name != "Science & Learning") addStandard(name, titles, optional = true)
        }

        val hero = featured(pages.highlights)
        val pool = RecyclerView.RecycledViewPool()
        val feed = RecyclerView(requireContext()).apply {
            tag = "homeFeed"
            setHasFixedSize(true)
            setItemViewCacheSize(4)
            itemAnimator = null
            layoutManager = object : LinearLayoutManager(context) {
                override fun calculateExtraLayoutSpace(state: RecyclerView.State, extraLayoutSpace: IntArray) {
                    extraLayoutSpace[0] = dp(cardHeight + 56)
                    extraLayoutSpace[1] = dp(cardHeight + 56)
                }

                // Reveal the focused row in this frame, even during repeated D-pad events.
                override fun requestChildRectangleOnScreen(
                    parent: RecyclerView, child: View, rect: android.graphics.Rect,
                    immediate: Boolean, focusedChildVisible: Boolean
                ): Boolean {
                    return super.requestChildRectangleOnScreen(parent, child, rect, true, focusedChildVisible)
                }
            }
        }
        class ShelfHolder(val container: LinearLayout) : RecyclerView.ViewHolder(container) {
            val heading = label("", 20f).apply {
                setTypeface(null, Typeface.BOLD)
                setPadding(0, dp(12), 0, dp(6))
            }
            var shelf: HomeShelf? = null
            val strip = HomeStrip(container.context).apply {
                val ahead = dp(cardWidth) * 3
                layoutManager = object : LinearLayoutManager(context, RecyclerView.HORIZONTAL, false) {
                    override fun calculateExtraLayoutSpace(state: RecyclerView.State, extraLayoutSpace: IntArray) {
                        val buffer = if (this@apply.hasFocus()) ahead else 0
                        extraLayoutSpace[0] = buffer
                        extraLayoutSpace[1] = buffer
                    }
                }.apply { initialPrefetchItemCount = 5 }
                setRecycledViewPool(pool)
                setHasFixedSize(true)
                itemAnimator = null
                isNestedScrollingEnabled = false
                tag = "shelf"
            }
            val cards = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
                override fun getItemCount() = (shelf?.logos?.size ?: 0) + (shelf?.titles?.size ?: 0) + if (shelf?.more != null) 1 else 0
                override fun getItemViewType(position: Int) = if (shelf?.logos?.isNotEmpty() == true) 2 else if (position < (shelf?.titles?.size ?: 0)) 0 else 1
                override fun onCreateViewHolder(parent: ViewGroup, type: Int): RecyclerView.ViewHolder {
                    val view = if (type == 0) TitleCard(cardWidth) else if (type == 2) android.widget.ImageButton(parent.context).apply {
                        foreground = cardOutline()
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        setPadding(dp(8), dp(8), dp(8), dp(8))
                        setOnFocusChangeListener { _, focused -> background = tile(if (focused) mint else ink) }
                    } else button("More") {}
                    view.layoutParams = RecyclerView.LayoutParams(dp(cardWidth), dp(cardHeight + 8))
                    return object : RecyclerView.ViewHolder(view) {}
                }
                override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                    val item = shelf ?: return
                    if (item.logos.isNotEmpty()) {
                        val name = item.logos[position]
                        val logo = holder.itemView as android.widget.ImageButton
                        logo.contentDescription = name
                        KidArtwork.bind(logo, brands?.images?.get(name))
                        logo.setOnClickListener {
                            model.channelMovies = false
                            rememberSection()
                            model.channel = name
                            home()
                        }
                    } else if (position < item.titles.size) (holder.itemView as TitleCard).bind(item.titles[position])
                    else holder.itemView.setOnClickListener { item.more?.invoke() }
                }
            }
            init {
                strip.adapter = cards
                container.addView(heading)
                container.addView(strip, -1, dp(cardHeight + 8))
            }
            fun bind(row: HomeShelf) {
                if (row === shelf) return
                strip.cursor = row.cursor
                strip.rowName = row.name
                shelf = row
                heading.text = row.name
                cards.notifyDataSetChanged()
                val cursor = row.cursor
                (strip.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(
                    cursor.target(cards.itemCount), cursor.offset
                )
            }
        }
        val adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun getItemCount() = rows.size + 1
            override fun getItemViewType(position: Int) = if (position == 0) 1 else 0
            override fun onCreateViewHolder(parent: ViewGroup, type: Int): RecyclerView.ViewHolder =
                if (type == 0) ShelfHolder(column()) else object : RecyclerView.ViewHolder(
                    FrameLayout(parent.context).apply {
                        // Match the viewport so translated previews stay inside the header.
                        layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, hero.layoutParams.height)
                    }
                ) {}
            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                if (holder is ShelfHolder) {
                    val start = android.os.SystemClock.elapsedRealtimeNanos()
                    holder.bind(rows[position - 1])
                    if (android.util.Log.isLoggable("KidFlixPerf", android.util.Log.DEBUG))
                        android.util.Log.d("KidFlixPerf", "Shelf bind ${rows[position - 1].name}: ${(android.os.SystemClock.elapsedRealtimeNanos()-start)/1000} us")
                } else if (hero.parent !== holder.itemView) {
                    (hero.parent as? ViewGroup)?.removeView(hero)
                    (holder.itemView as FrameLayout).addView(hero)
                }
            }
        }
        feed.adapter = adapter
        body.addView(feed, remainingSpace())
        homeExpansion?.cancel()
        homeExpansion = viewLifecycleOwner.lifecycleScope.launch {
            val history = try {
                kotlinx.coroutines.withTimeoutOrNull(4000L) {
                    withContext(Dispatchers.IO) { model.watchRows(pages.catalog.associateBy { it.key }) }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { android.util.Log.w("KidFlix", "Watch history unavailable", error); null }
            val (watching, repeats) = history ?: (emptyList<KidTitle>() to emptyList())
            val historyRows = mutableListOf<HomeShelf>()
            add("Continue Watching", watching, historyRows) { collectionPage("Continue Watching", watching) }
            add("Watch Again", repeats, historyRows) { collectionPage("Watch Again", repeats) }
            rows.addAll(0, historyRows)
            if (historyRows.isNotEmpty()) adapter.notifyItemRangeInserted(1, historyRows.size)
            restoreTitleMenuHomeFocus(feed, rows)
            val visibleRows = (body.height - hero.layoutParams.height).coerceAtLeast(0) / dp(cardHeight + 8) + 1
            val count = (feed.width.coerceAtLeast(dp(cardWidth)) + dp(cardWidth) - 1) / dp(cardWidth)
            startup?.join()
            model.warmRemaining(watching, repeats.take(count), rows.take(visibleRows).flatMap { it.titles.take(count) }, firstGridPageSize())
            val channels = pages.brands.await()
            if (model.pages !== pages) return@launch
            brands = channels
            if (channels.channels.isNotEmpty()) {
                rows.add(HomeShelf("Channels", emptyList(), null, channels.channels.keys.toList()))
                adapter.notifyItemInserted(rows.size)
            }
        }
    }

    private fun featured(items: List<KidTitle>): View {
        if (items.isEmpty()) return View(requireContext()).apply { layoutParams = FrameLayout.LayoutParams(-1, 0) }
        val panel = FrameLayout(requireContext()).apply {
            isFocusable = true
            tag = "featured"
            background = tile(ink)
            clipToOutline = true
        }
        val width = dp(resources.configuration.screenWidthDp - KidNavigationRail.WIDTH - 28)
        val cardWidth = width * 64 / 100
        val cardHeight = cardWidth * 9 / 16
        val gap = dp(12)
        class Slide {
            val frame = FrameLayout(requireContext()).apply {
                background = tile(Color.rgb(34, 57, 77))
                clipToOutline = true
            }
            val name = label("", 20f).apply { gravity = Gravity.CENTER }
            val image = ImageView(requireContext()).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
            var key: String? = null
            init {
                frame.addView(name, -1, -1)
                frame.addView(image, -1, -1)
                panel.addView(frame, FrameLayout.LayoutParams(cardWidth, cardHeight, Gravity.CENTER))
            }
        }
        // Rebind only beyond the clipped edges. Both incoming previews are already mounted.
        val slides = List(6) { Slide().apply { frame.visibility = View.INVISIBLE } }
        var offsets = listOf(0, -1, 1)
        val fades = listOf(Gravity.LEFT, Gravity.RIGHT).map { edge ->
            View(requireContext()).apply {
                background = GradientDrawable(if (edge == Gravity.LEFT) GradientDrawable.Orientation.LEFT_RIGHT
                    else GradientDrawable.Orientation.RIGHT_LEFT, intArrayOf(ink, Color.TRANSPARENT))
                panel.addView(this, FrameLayout.LayoutParams(width / 9, -1, edge))
            }
        }
        val dots = LinearLayout(requireContext()).apply { gravity = Gravity.CENTER }
        repeat(items.size) {
            dots.addView(View(requireContext()), LinearLayout.LayoutParams(dp(5), dp(5)).apply {
                setMargins(dp(2), 0, dp(2), 0)
            })
        }
        panel.addView(dots, FrameLayout.LayoutParams(-1, dp(16), Gravity.BOTTOM))
        val focusRing = GradientDrawable().apply {
            cornerRadius = dp(8).toFloat()
            setColor(Color.TRANSPARENT)
            setStroke(dp(2), mint)
        }
        var centerFrame: FrameLayout? = null
        var index = 0
        fun show(i: Int, animate: Boolean = true) {
            index = (i + items.size) % items.size
            val titles = offsets.map { items[Math.floorMod(index + it, items.size)] }
            val free = slides.toMutableList()
            val assigned = titles.map { title -> free.firstOrNull { it.key == title.key }?.also { free.remove(it) } }
            for (position in titles.indices) {
                val slide = assigned[position] ?: free.removeAt(0)
                val title = titles[position]
                val offset = offsets[position]
                slide.image.tag = "hero:$offset"
                slide.frame.visibility = View.VISIBLE
                val center = offset == 0
                val x = offset * (cardWidth * 0.94f + gap)
                val scale = if (center) 1f else 0.88f
                val alpha = if (center) 1f else 0.78f
                slide.frame.animate().cancel()
                val reused = slide.key == title.key
                if (!reused) {
                    slide.key = title.key
                    slide.name.text = title.name
                    KidArtwork.bindTitle(slide.image, model.artworkChoices(title, true), true)
                }
                if (animate && reused && kotlin.math.abs(slide.frame.translationX - x) < cardWidth * 2.5f) {
                    slide.frame.animate().translationX(x).scaleX(scale).scaleY(scale).alpha(alpha).setDuration(150).start()
                } else {
                    slide.frame.translationX = x
                    slide.frame.scaleX = scale
                    slide.frame.scaleY = scale
                    slide.frame.alpha = alpha
                }
                slide.frame.foreground = if (center && panel.isFocused) focusRing else null
                if (center) {
                    centerFrame = slide.frame
                    slide.frame.bringToFront()
                }
            }
            free.forEach {
                it.frame.animate().cancel()
                it.frame.visibility = View.INVISIBLE
                it.image.tag = null
            }
            fades.forEach { it.bringToFront() }
            dots.bringToFront()
            if (panel.isFocused) warmBackdrop(items[index])
            panel.contentDescription = items[index].name
            for (position in items.indices) dots.getChildAt(position).background = tile(if (position == index) mint else Color.GRAY)
        }
        // Stage a cold center offscreen. Selection, description and OK advance atomically.
        var requested = 0
        var generation = 0
        fun move(step: Int) {
            requested = Math.floorMod(requested + step, items.size)
            val target = requested
            val token = ++generation
            val title = items[target]
            if (target == index) return
            val adjacent = Math.floorMod(target - index, items.size) in listOf(1, items.size - 1)
            val mounted = slides.firstOrNull { it.key == title.key }
            if (mounted?.image?.drawable != null) {
                show(target, adjacent)
                return
            }
            val slide = mounted ?: slides.first { it.frame.visibility == View.INVISIBLE }
            slide.key = title.key
            slide.name.text = title.name
            KidArtwork.bindTitle(slide.image, model.artworkChoices(title, true), true) {
                if (generation == token && slide.key == title.key && panel.isFocused && panel.hasWindowFocus()) {
                    generation++
                    show(target, adjacent)
                }
            }
        }
        panel.setOnFocusChangeListener { _, focused ->
            if (!focused) {
                generation++
                requested = index
            }
            centerFrame?.foreground = if (focused) focusRing else null
            if (focused) warmBackdrop(items[index])
        }
        titleKeys(panel) { key, event ->
            if (key != KeyEvent.KEYCODE_DPAD_LEFT && key != KeyEvent.KEYCODE_DPAD_RIGHT) false
            else {
                if (event.action == KeyEvent.ACTION_DOWN) {
                    move(if (key == KeyEvent.KEYCODE_DPAD_RIGHT) 1 else -1)
                }
                true
            }
        }
        panel.setOnClickListener { generation++; requested = index; openTitle(items[index], carousel = true) }
        attachTitleOptions(panel) { generation++; requested = index; items[index] }
        panel.layoutParams = FrameLayout.LayoutParams(-1, cardHeight + dp(22))
        val selected = titleMenuFocus?.takeIf { it.homeRow == 0 }?.key
        show(items.indexOfFirst { it.key == selected }.coerceAtLeast(0), false)
        requested = index
        val expand: () -> Unit = {
            offsets = listOf(0, -1, 1, -2, 2)
            show(index, false)
        }
        if (view?.findViewWithTag<View>("startup") != null) afterSplash = expand else expand()
        return panel
    }

    private fun collectionPage(name: String, items: List<KidTitle>, initialSort: String = "Featured") {
        rememberSection()
        model.openCollection(name, items)
        body.removeAllViews()
        status.visibility = View.VISIBLE
        status.text = name
        model.sort = initialSort
        sortedPage(false, model.collectionItems)
        browseBack.isEnabled = true
        focusContent()
    }

    private fun focusItem(list: RecyclerView, index: Int, focus: (View) -> Unit = { it.requestFocus() }) {
        if (index !in 0 until (list.adapter?.itemCount ?: 0)) return
        val attached = list.findViewHolderForAdapterPosition(index)
        if (attached != null) {
            focus(attached.itemView)
            return
        }
        val origin = list.rootView.findFocus()
        list.doOnNextLayout {
            if (list.isAttachedToWindow && list.isShown && list.rootView.findFocus() === origin)
                list.findViewHolderForAdapterPosition(index)?.itemView?.let(focus)
        }
        list.scrollToPosition(index)
    }

    private fun routeDirection(current: View, event: KeyEvent): Boolean {
        val key = event.keyCode
        val up = key == KeyEvent.KEYCODE_DPAD_UP
        val down = key == KeyEvent.KEYCODE_DPAD_DOWN
        val left = key == KeyEvent.KEYCODE_DPAD_LEFT
        val right = key == KeyEvent.KEYCODE_DPAD_RIGHT
        if (!up && !down && !left && !right) return false
        val parents = generateSequence(current) { it.parent as? View }.toList()
        fun railFocus() { destinations[model.destination]?.requestFocus() }
        val feed = parents.firstOrNull { it.tag == "homeFeed" } as? RecyclerView
        if (feed != null) {
            val row = feed.findContainingViewHolder(current)?.bindingAdapterPosition ?: return true
            if (row == RecyclerView.NO_POSITION) return true
            val strip = parents.filterIsInstance<HomeStrip>().firstOrNull()
            val col = strip?.findContainingViewHolder(current)?.bindingAdapterPosition ?: 0
            if (up || down) {
                if (!homeRepeatGate.accept(event.repeatCount, android.os.SystemClock.uptimeMillis())) return true
                strip?.cursor?.remember(col, strip.findContainingItemView(current)?.left ?: 0)
                focusItem(feed, row + if (up) -1 else 1) { item ->
                    val next = item.findViewWithTag<HomeStrip>("shelf")
                    fun reveal() {
                        // Include the heading, even when only the card requested focus.
                        val dy = rowScrollDelta(item.top, item.bottom, feed.height)
                        if (dy != 0) feed.scrollBy(0, dy)
                    }
                    if (next == null) {
                        if (item.findViewWithTag<View>("featured")?.requestFocus() == true) reveal()
                    } else {
                        val cursor = next.cursor
                        focusItem(next, cursor.target(next.adapter?.itemCount ?: 0)) { card ->
                            if (next.cursor === cursor && card.requestFocus()) reveal()
                        }
                    }
                }
                return true
            }
            if (strip == null) return false
            if (left && col == 0) railFocus() else focusItem(strip, col + if (left) -1 else 1)
            return true
        }
        val tabs = body.findViewWithTag<LinearLayout>("sortTabs")
        val letters = body.findViewWithTag<View>("letters")?.takeIf { it.isShown }
        val grid = body.findViewWithTag<RecyclerView>("titleGrid")
        if (grid != null && (current === letters || current === searchField || tabs in parents) && down) {
            if (tabs in parents && letters != null) letters.requestFocus()
            else {
                val adapter = grid.adapter ?: return true
                (0 until adapter.itemCount).firstOrNull { adapter.getItemViewType(it) == 0 }?.let { focusItem(grid, it) }
            }
            return true
        }
        if (grid != null && grid in parents) {
            val manager = grid.layoutManager as androidx.recyclerview.widget.GridLayoutManager
            val adapter = grid.adapter ?: return true
            val pos = grid.findContainingViewHolder(current)?.bindingAdapterPosition ?: return true
            if (pos < 0) return true
            val spans = manager.spanSizeLookup
            val count = manager.spanCount
            val group = spans.getSpanGroupIndex(pos, count)
            val col = spans.getSpanIndex(pos, count)
            if (left || right) {
                val target = pos + if (left) -1 else 1
                if (left && col == 0) railFocus()
                else if (target in 0 until adapter.itemCount && adapter.getItemViewType(target) == 0 &&
                    spans.getSpanGroupIndex(target, count) == group) focusItem(grid, target)
            } else {
                var p = pos
                val step = if (up) -1 else 1
                do { p += step } while (p in 0 until adapter.itemCount &&
                    (adapter.getItemViewType(p) != 0 || spans.getSpanGroupIndex(p, count) == group))
                if (p in 0 until adapter.itemCount) {
                    val newGroup = spans.getSpanGroupIndex(p, count)
                    val first = p - spans.getSpanIndex(p, count)
                    var target = first
                    while (target < first + col && target + 1 < adapter.itemCount &&
                        spans.getSpanGroupIndex(target + 1, count) == newGroup) target++
                    focusItem(grid, target)
                } else if (up) {
                    val selected = tabs?.let { row -> (0 until row.childCount).map(row::getChildAt).firstOrNull { it.isSelected } ?: row.getChildAt(0) }
                    (letters ?: selected ?: searchField.takeIf { it.isShown })?.requestFocus()
                }
            }
            return true
        }
        val brand = parents.firstOrNull { it.tag == "brandRow" } as? LinearLayout
        if (brand != null && (up || down)) {
            val container = brand.parent as ViewGroup
            val row = container.getChildAt(container.indexOfChild(brand) + if (up) -1 else 1) as? LinearLayout
            if (row?.tag == "brandRow") row.getChildAt(brand.indexOfChild(current).coerceIn(0, row.childCount - 1))?.requestFocus()
            return true
        }
        if (current === searchField || parents.any { it.tag == "detailPage" }) return false
        val direction = when { up -> View.FOCUS_UP; down -> View.FOCUS_DOWN; left -> View.FOCUS_LEFT; else -> View.FOCUS_RIGHT }
        if (current.focusSearch(direction) in destinations.values) {
            if (left) railFocus()
            return true
        }
        return false
    }

    private fun titleRow(singleStep: Boolean = false) = object : LinearLayout(requireContext()) {
        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            val step = when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> -1
                KeyEvent.KEYCODE_DPAD_RIGHT -> 1
                else -> return super.dispatchKeyEvent(event)
            }
            if (singleStep && event.repeatCount > 0) return true
            val index = indexOfChild(focusedChild)
            if (index < 0) return super.dispatchKeyEvent(event)
            if (event.action == KeyEvent.ACTION_DOWN) {
                if (index == 0 && step < 0 && body.hasFocus()) destinations[model.destination]?.requestFocus()
                else getChildAt(index + step)?.takeIf { it.isFocusable && it.isShown }?.requestFocus()
            }
            return true
        }
    }

    private fun channelPage(brand: String) {
        val titles = brands!!.channels[brand].orEmpty()
        val tabs = titleRow(singleStep = true).apply { tag = "sortTabs" }
        body.addView(tabs)
        val grid = column()
        body.addView(grid, remainingSpace())
        fun display(movies: Boolean) {
            job?.cancel()
            model.channelMovies = movies
            for (i in 0 until tabs.childCount) tabs.getChildAt(i).isSelected = tabs.getChildAt(i).tag == movies
            val items = titles.filter { it.shelf.movie == movies }
            grid.removeAllViews()
            browseGrid(grid, items)
            if (items.isEmpty()) grid.addView(label("No visible titles", 16f))
        }
        val types = listOf(false, true)
        types.forEach { movie ->
            tabs.addView(button(if (movie) "Movies" else "TV Shows") { display(movie) }.apply {
                tag = movie
                background = StateListDrawable().apply {
                    addState(intArrayOf(android.R.attr.state_focused), tile(mint))
                    addState(intArrayOf(android.R.attr.state_selected), tile(Color.rgb(34, 114, 109)))
                    addState(intArrayOf(), tile(ink))
                }
                isSelected = movie == model.channelMovies
            })
        }
        display(if (titles.any { it.shelf.movie == model.channelMovies }) model.channelMovies else titles.firstOrNull()?.shelf?.movie ?: false)
    }

    private fun appCards(parent: LinearLayout) {
        val groups = brands!!.apps
        parent.addView(label("US streaming availability • JustWatch via TMDb", 14f))
        brandGrid(parent, groups.keys.toList()) { name -> collectionPage(name, groups.getValue(name)) }
    }
    private fun channelCards(parent: LinearLayout) {
        val brands = brands!!.channels.keys.toList()
        brandGrid(parent, brands) { brand ->
            model.channelMovies = false
            rememberSection()
            model.channel = brand
            home()
        }
    }

    private fun brandGrid(parent: LinearLayout, names: List<String>, selectBrand: (String) -> Unit) {
        val columns = 4
        val width = (resources.configuration.screenWidthDp - KidNavigationRail.WIDTH - 28) / columns
        names.chunked(columns).forEach { group ->
            val row = titleRow().apply { tag = "brandRow" }
            group.forEach { name ->
                val light = name in setOf("Disney", "Cartoon Network", "Universal / DreamWorks", "Nickelodeon", "Fox Kids / 4Kids TV")
                val color = if (light) Color.rgb(225, 235, 241) else ink
                val card = FrameLayout(requireContext()).apply {
                    isFocusable = true
                    clipToOutline = true
                    background = tile(color)
                    foreground = cardOutline()
                    contentDescription = name
                    setOnClickListener { selectBrand(name) }
                }
                val fallback = label(name, 17f).apply {
                    gravity = Gravity.CENTER
                    setTextColor(if (light) ink else Color.WHITE)
                    setTypeface(null, Typeface.BOLD)
                }
                card.addView(fallback, -1, -1)
                brands!!.images[name]?.let { url ->
                    val logo = ImageView(requireContext()).apply {
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        setPadding(dp(8), dp(5), dp(8), dp(5))
                    }
                    card.addView(logo, -1, -1)
                    KidArtwork.bind(logo, url) { loaded -> fallback.visibility = if (loaded) View.INVISIBLE else View.VISIBLE }
                }
                row.addView(card, LinearLayout.LayoutParams(dp(width - 10), dp((width - 10) * 9 / 16)).apply {
                    setMargins(dp(5), dp(5), dp(5), dp(5))
                })
            }
            parent.addView(row)
        }
    }

    private fun input(label: String, value: String, save: (String) -> Unit) {
        val field = EditText(requireContext()).apply { setSingleLine(); setText(value) }
        AlertDialog.Builder(requireContext()).setTitle(label).setView(field)
            .setNegativeButton("Cancel",null).setPositiveButton("OK") { _,_ -> save(field.text.toString().trim()) }.show()
    }
    private fun catalogRatingSettings() {
        AlertDialog.Builder(requireContext()).setTitle("Age ratings")
            .setItems(arrayOf("Movies: G, PG, PG-13", "TV: TV-Y through TV-14", "Approved unrated titles")) { _, item ->
                when (item) {
                    0 -> showRatingChoices("Movie ratings", KidContentFilters.movieRatings)
                    1 -> showRatingChoices("TV ratings", KidContentFilters.tvRatings)
                    else -> {
                        val filters = model.contentFilters()
                        val checked = booleanArrayOf(filters.allowApprovedUnrated)
                        AlertDialog.Builder(requireContext()).setTitle("Approved unrated titles")
                            .setMultiChoiceItems(arrayOf("Allow approved unrated PBS KIDS and educators"), checked) { _, _, allow -> checked[0] = allow }
                            .setNegativeButton("Cancel", null)
                            .setPositiveButton("Save") { _, _ -> saveCatalogFilters(filters.copy(allowApprovedUnrated = checked[0])) }
                            .show()
                    }
                }
            }.show()
    }

    private fun showRatingChoices(title: String, ratings: List<String>) {
        val filters = model.contentFilters()
        val checked = ratings.map { it in filters.allowedRatings }.toBooleanArray()
        AlertDialog.Builder(requireContext()).setTitle(title + " · checked means allowed")
            .setMultiChoiceItems(ratings.toTypedArray(), checked) { _, index, allowed -> checked[index] = allowed }
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                val enabled = ratings.filterIndexed { index, _ -> checked[index] }
                saveCatalogFilters(filters.copy(allowedRatings = filters.allowedRatings - ratings.toSet() + enabled))
            }.show()
    }

    private fun catalogContentSettings() {
        val filters = model.contentFilters()
        val formats = KidContentFormat.entries
        val tags = KidContentTag.entries
        val checked = (formats.map { it !in filters.hiddenFormats } + tags.map { it !in filters.hiddenTags }).toBooleanArray()
        val labels = formats.map { if (it in setOf(KidContentFormat.MOVIE, KidContentFormat.SERIES)) it.caption + " (format not verified)" else it.caption } +
            tags.map { it.caption }
        AlertDialog.Builder(requireContext()).setTitle("Content types · checked means allowed")
            .setMultiChoiceItems(labels.toTypedArray(), checked) { _, index, allowed -> checked[index] = allowed }
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                saveCatalogFilters(filters.copy(
                    hiddenFormats = formats.filterIndexed { index, _ -> !checked[index] }.toSet(),
                    hiddenTags = tags.filterIndexed { index, _ -> !checked[formats.size + index] }.toSet()))
            }.show()
    }

    private fun saveCatalogFilters(filters: KidContentFilters) {
        model.saveContentFilters(filters)
        rebuildCatalogAfterSettings()
    }

    private fun rebuildCatalogAfterSettings() {
        sections.clear()
        catalogNavigation?.cancel()
        catalogNavigation = viewLifecycleOwner.lifecycleScope.launch {
            model.awaitCatalog()
            if (isActive && model.destination == Destination.SETTINGS) home()
        }
    }

    private fun findTitleForTagEdit() {
        input("Find a title by name", "") { query ->
            if (query.isBlank()) return@input
            val matches = model.findTitleForTagEdit(query)
            if (matches.isEmpty()) {
                Toast.makeText(requireContext(), "No catalog titles found", Toast.LENGTH_SHORT).show()
                return@input
            }
            val choices = matches.map {
                listOf(it.name, it.releaseDate.take(4), if (it.shelf.movie) "Movie" else "TV").joinToString(" · ")
            }
            AlertDialog.Builder(requireContext()).setTitle("Choose a title")
                .setItems(choices.toTypedArray()) { _, item -> editTitleTags(matches[item]) }
                .setNegativeButton("Cancel", null).show()
        }
    }

    private fun editTitleTags(title: KidTitle, afterEdit: () -> Unit = { rebuildCatalogAfterSettings() }) {
        val existing = model.contentOf(title)
        val formats = KidContentFormat.entries.filter {
            when (it) {
                KidContentFormat.ANIMATED_FEATURE, KidContentFormat.LIVE_ACTION_FEATURE, KidContentFormat.MOVIE -> title.shelf.movie
                KidContentFormat.ANIMATED_SERIES, KidContentFormat.LIVE_ACTION_SERIES, KidContentFormat.SERIES -> !title.shelf.movie
                else -> true
            }
        }
        var format = existing.format
        AlertDialog.Builder(requireContext()).setTitle("${title.name} · Format")
            .setSingleChoiceItems(formats.map { it.caption }.toTypedArray(), formats.indexOf(format)) { _, index -> format = formats[index] }
            .setNeutralButton("Reset") { _, _ ->
                model.saveTitleTagEdit(title, null, null)
                afterEdit()
            }
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Next") { _, _ ->
                val tags = KidContentTag.entries
                val checked = tags.map { it in existing.tags }.toBooleanArray()
                AlertDialog.Builder(requireContext()).setTitle("${title.name} · Tags")
                    .setMultiChoiceItems(tags.map { it.caption }.toTypedArray(), checked) { _, index, enabled -> checked[index] = enabled }
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Save") { _, _ ->
                        model.saveTitleTagEdit(title, format, tags.filterIndexed { index, _ -> checked[index] }.toSet())
                        afterEdit()
                    }.show()
            }.show()
    }

    private data class TitleMenuFocus(
        val key: String,
        val homeRow: Int,
        val rowName: String?,
        val item: Int,
        val gridState: android.os.Parcelable?,
    )

    private data class TitleMenuSurface(
        val destination: Destination,
        val collection: String?,
        val collectionItems: List<KidTitle>,
        val shelf: Shelf?,
        val query: String,
        val sort: String,
        val focus: TitleMenuFocus,
    )

    // Some TV remotes deliver a single down/up pair, others send long-press repeats.
    // Own the pair so a slow UI thread cannot turn a hold into a normal click.
    private fun titleKeys(view: View, other: (Int, KeyEvent) -> Boolean = { _, _ -> false }) {
        val timeout = android.view.ViewConfiguration.getLongPressTimeout().toLong()
        var down: Long? = null
        var selected: Any? = null
        fun matches() = view.isFocused && view.isAttachedToWindow && view.hasWindowFocus() && selected == view.tag
        val hold = Runnable {
            if (down != null && matches()) {
                down = null
                view.performLongClick()
            }
        }
        view.setOnKeyListener { _, key, event ->
            if (key != KeyEvent.KEYCODE_DPAD_CENTER && key != KeyEvent.KEYCODE_ENTER &&
                key != KeyEvent.KEYCODE_NUMPAD_ENTER && key != KeyEvent.KEYCODE_BUTTON_A) {
                if (event.action == KeyEvent.ACTION_DOWN) {
                    view.removeCallbacks(hold)
                    down = null
                }
                return@setOnKeyListener other(key, event)
            }
            when (event.action) {
                KeyEvent.ACTION_DOWN -> if (event.repeatCount == 0) {
                    view.removeCallbacks(hold)
                    down = event.downTime
                    selected = view.tag
                    view.postDelayed(hold, timeout)
                } else if (event.isLongPress || event.eventTime - event.downTime >= timeout) {
                    hold.run()
                }
                KeyEvent.ACTION_UP -> {
                    view.removeCallbacks(hold)
                    val start = down
                    down = null
                    if (start != null && matches() && !event.isCanceled) {
                        if (event.eventTime - start >= timeout) view.performLongClick() else view.performClick()
                    }
                }
            }
            true
        }
    }

    private fun attachTitleOptions(view: View, title: () -> KidTitle?) {
        view.setOnLongClickListener {
            val selected = title() ?: return@setOnLongClickListener false
            showTitleOptions(selected, view)
            true
        }
        ViewCompat.replaceAccessibilityAction(view,
            AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_LONG_CLICK, "Title options") { target, _ ->
            target.performLongClick()
        }
    }

    private fun captureTitleMenuSurface(source: View, title: KidTitle): TitleMenuSurface {
        val parents = generateSequence(source) { it.parent as? View }.toList()
        val feed = parents.filterIsInstance<RecyclerView>().firstOrNull { it.tag == "homeFeed" }
        val strip = parents.filterIsInstance<HomeStrip>().firstOrNull()
        val grid = parents.filterIsInstance<RecyclerView>().firstOrNull { it.tag == "titleGrid" }
        val item = (strip ?: grid)?.findContainingViewHolder(source)?.bindingAdapterPosition ?: 0
        val homeRow = feed?.findContainingViewHolder(source)?.bindingAdapterPosition ?: -1
        return TitleMenuSurface(model.destination, model.collection, model.collectionItems, model.shelf, model.query,
            model.sort, TitleMenuFocus(title.key, homeRow, strip?.rowName, item.coerceAtLeast(0), grid?.layoutManager?.onSaveInstanceState()))
    }

    private fun panel(source: View, heading: String, actions: List<Pair<String, () -> Unit>>) {
        val dialog = android.app.Dialog(requireContext())
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        val content = column().apply {
            background = tile(ink)
            setPadding(dp(16), dp(12), dp(16), dp(16))
            addView(label(heading, 17f).apply {
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
            })
        }
        for ((caption, action) in actions) {
            content.addView(button(caption) {
                dialog.dismiss()
                action()
            }.apply { textSize = 15f }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        }
        dialog.setOnKeyListener { _, key, event ->
            event.action == KeyEvent.ACTION_DOWN && event.repeatCount > 0 &&
                (key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_ENTER || key == KeyEvent.KEYCODE_BUTTON_A)
        }
        dialog.setContentView(ScrollView(requireContext()).apply { addView(content) })
        dialog.setOnCancelListener { source.post { if (source.isAttachedToWindow) source.requestFocus() } }
        dialog.show()
        dialog.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            setDimAmount(0.28f)
            setLayout(dp(310), ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        content.getChildAt(1).requestFocus()
    }

    private var undoBar: View? = null
    private fun undo(message: String, action: () -> Unit) {
        val frame = requireView() as FrameLayout
        undoBar?.let { frame.removeView(it) }
        val bar = button("$message   ·   Undo") {
            undoBar?.let { frame.removeView(it) }
            action()
        }
        undoBar = bar
        frame.addView(bar, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = dp(18)
        })
        // Hand off focus after the replacement row has been laid out. Back dismisses undo.
        var previous: View? = null
        fun dismiss() {
            val focused = bar.hasFocus()
            if (bar.parent === frame) frame.removeView(bar)
            if (undoBar === bar) undoBar = null
            if (focused && previous?.isShown == true) previous?.requestFocus()
        }
        bar.setOnKeyListener { _, key, event ->
            when (key) {
                KeyEvent.KEYCODE_BACK -> {
                    if (event.action == KeyEvent.ACTION_UP) dismiss()
                    true
                }
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> { dismiss(); true }
                else -> false
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            catalogNavigation?.join()
            bar.post {
                if (bar.isAttachedToWindow) {
                    previous = frame.findFocus()
                    bar.requestFocus()
                }
            }
        }
        bar.postDelayed({ dismiss() }, 7000)
    }

    private fun showTitleOptions(title: KidTitle, source: View) {
        val surface = captureTitleMenuSurface(source, title)
        val actions = mutableListOf<Pair<String, () -> Unit>>()
        for (row in model.historyRowsForTitle(title.key)) {
            if (row.label != (surface.focus.rowName ?: surface.collection)) continue
            actions += "Remove from ${row.label}" to {
                model.dismissHistoryTitle(title, row)
                refreshAfterTitleAction(surface, dismissed = row, catalogChanged = false)
                undo("Removed from ${row.label}") {
                    model.restoreHistoryTitle(title.key, row)
                    refreshAfterTitleAction(surface)
                }
            }
        }
        actions += (if (title.shelf.movie) "Hide movie" else "Hide series") to {
            model.hide(title)
            refreshAfterTitleAction(surface)
            undo("Title hidden") {
                model.restore(title.key)
                refreshAfterTitleAction(surface)
            }
        }
        val content = model.contentOf(title)
        val types = mutableListOf<Pair<String, () -> Unit>>()
        fun choice(caption: String, change: (KidContentFilters) -> KidContentFilters) {
            types += caption to {
                panel(source, "Hide all $caption across KidFlix?", listOf(
                    "Cancel" to { source.requestFocus(); Unit },
                    "Hide all" to {
                        model.saveContentFilters(change(model.contentFilters()))
                        refreshAfterTitleAction(surface)
                    }
                ))
            }
        }
        if (content.format !in setOf(KidContentFormat.MOVIE, KidContentFormat.SERIES)) {
            choice(content.format.caption) { it.copy(hiddenFormats = it.hiddenFormats + content.format) }
        }
        for (tag in content.tags) choice(tag.caption) { it.copy(hiddenTags = it.hiddenTags + tag) }
        if (types.isNotEmpty()) actions += "Hide a content type…" to { panel(source, "Content type", types) }
        panel(source, title.name, actions)
    }

    private fun refreshAfterTitleAction(surface: TitleMenuSurface, dismissed: KidHistoryRow? = null,
                                        catalogChanged: Boolean = true) {
        sections.remove(Destination.HOME)
        if (!catalogChanged && surface.focus.homeRow < 0 && surface.collection != dismissed?.label) return
        sections.remove(surface.destination)
        job?.cancel()
        catalogNavigation?.cancel()
        catalogNavigation = viewLifecycleOwner.lifecycleScope.launch {
            if (catalogChanged) {
                model.awaitCatalog()
                if (model.channel != null) brands = model.pages?.brands?.await()
            }
            if (!isActive || model.destination != surface.destination) return@launch
            titleMenuFocus = surface.focus
            pendingGridFocus = false
            when {
                surface.collection != null -> {
                    val visible = model.catalog().associateBy { it.key }
                    val remaining = surface.collectionItems.mapNotNull { previous ->
                        visible[previous.key]?.takeUnless { dismissed?.label == surface.collection && previous.key == surface.focus.key }
                    }
                    if (remaining.isNotEmpty()) collectionPage(surface.collection, remaining, surface.sort)
                    else {
                        // Returning to an empty More screen would leave a stale row on Back.
                        titleMenuFocus = if (surface.destination == Destination.HOME) surface.focus.copy(
                            homeRow = 1, rowName = surface.collection, item = 0, gridState = null
                        ) else null
                        home()
                        if (titleMenuFocus == null) focusContent()
                    }
                }
                surface.query.isNotEmpty() || surface.shelf != null -> {
                    model.search(surface.shelf, surface.query)
                }
                else -> {
                    model.sort = surface.sort
                    home()
                }
            }
        }
    }

    private fun restoreTitleMenuHomeFocus(feed: RecyclerView, rows: List<HomeShelf>) {
        val saved = titleMenuFocus?.takeIf { it.homeRow >= 0 } ?: return
        titleMenuFocus = null
        val exactRow = rows.indexOfFirst { it.name == saved.rowName }.takeIf { it >= 0 }?.plus(1)
        val row = exactRow ?: saved.homeRow.coerceIn(0, rows.size)
        feed.post {
            if (!feed.isAttachedToWindow || rail.hasFocus() || undoBar?.hasFocus() == true) return@post
            focusItem(feed, row) { view ->
                val strip = view.findViewWithTag<HomeStrip>("shelf")
                if (strip == null) view.findViewWithTag<View>("featured")?.requestFocus()
                else {
                    val cards = rows.getOrNull(row - 1)?.titles.orEmpty()
                    val position = cards.indexOfFirst { it.key == saved.key }.takeIf { it >= 0 }
                        ?: saved.item.coerceAtMost(((strip.adapter?.itemCount ?: 0) - 1).coerceAtLeast(0))
                    focusItem(strip, position)
                }
            }
        }
    }

    private fun restoreTitleMenuGridFocus(grid: RecyclerView, entries: List<GridItem>): Boolean {
        val saved = titleMenuFocus?.takeIf { it.homeRow < 0 } ?: return false
        titleMenuFocus = null
        pendingGridFocus = false
        val position = entries.indexOfFirst { it.title?.key == saved.key }.takeIf { it >= 0 }
            ?: entries.indices.filter { entries[it].title != null }.minByOrNull { kotlin.math.abs(it - saved.item) }
        grid.post {
            if (!grid.isAttachedToWindow || rail.hasFocus()) return@post
            if (position != null) {
                saved.gridState?.let { grid.layoutManager?.onRestoreInstanceState(it) }
                focusItem(grid, position)
            } else if (searchField.isShown) searchField.requestFocus()
            else body.findViewWithTag<View>("sortTabs")?.requestFocus(View.FOCUS_FORWARD)
        }
        return true
    }

    private fun restoreWatchRows() {
        val rows = KidHistoryRow.entries.filter { model.dismissedHistoryTitles(it).isNotEmpty() }
        if (rows.isEmpty()) {
            Toast.makeText(requireContext(), "No titles removed from Watch rows", Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(requireContext()).setTitle("Restore to a Watch row")
            .setItems(rows.map { it.label }.toTypedArray()) { _, index ->
                val row = rows[index]
                val titles = model.dismissedHistoryTitles(row).entries.toList()
                AlertDialog.Builder(requireContext()).setTitle("Restore to ${row.label}")
                    .setItems(titles.map { it.value }.toTypedArray()) { _, titleIndex ->
                        model.restoreHistoryTitle(titles[titleIndex].key, row)
                        sections.remove(Destination.HOME)
                        Toast.makeText(requireContext(), "Restored to ${row.label}", Toast.LENGTH_SHORT).show()
                    }.setNegativeButton("Cancel", null).show()
            }.setNegativeButton("Cancel", null).show()
    }

    private fun settings(n: Int) {
        if (n == 0) {
            val items = model.hiddenTitles()
            if (items.isEmpty()) Toast.makeText(requireContext(),"No hidden titles",Toast.LENGTH_SHORT).show()
            else AlertDialog.Builder(requireContext()).setTitle("Select a title to restore")
                .setItems(items.map { it.value.toString() }.toTypedArray()) { _, i ->
                    model.restore(items[i].key)
                    if (model.shelf != null || model.query.isNotEmpty()) open(model.shelf,model.query) else home()
                }.show()
        } else input("TMDb API key","") { model.setApiKey(it)
            if (model.shelf != null || model.query.isNotBlank()) open(model.shelf,model.query)
        }
    }
    private fun open(selection: Shelf?, term: String) {
        if (selection != null) rememberSection()
        status.visibility = View.VISIBLE
        job?.cancel()
        browseBack.isEnabled = true
        if (selection == null) body.removeAllViews()
        model.search(selection, term)
    }
    private fun render() {
        val focused = body.findFocus()?.tag as? KidTitle
        val results = model.searchResults.value ?: return
        val visible = results.titles
        status.text = (model.shelf?.label ?: "Search · ${model.query}") + if (visible.isEmpty()) " · No matching titles" else ""
        body.removeAllViews()
        val term = model.query
        val query = if (term.equals("Miss Rachel", true)) "Ms. Rachel" else term
        val feed = if (model.shelf == null && term.length >= 3)
            KidDiscovery.Feed("search/multi", mapOf("query" to query, "include_adult" to "false")) else null
        browseGrid(body, visible, feed = feed)
        if (focused != null) body.post { body.findViewWithTag<View>(focused)?.requestFocus() }
    }

    private data class GridItem(val title: KidTitle?, val heading: String = "") {
        val key get() = title?.key ?: "heading/$heading"
    }
    private fun browseGrid(parent: LinearLayout, items: List<KidTitle>, mode: String = "",
                           feed: KidDiscovery.Feed? = null, initial: String? = null) {
        fun rows(titles: List<KidTitle>) = buildList {
            var previous = ""
            for (title in titles) {
                val heading = when (mode) {
                    "Alphabetical" -> model.titleInitial(title)
                    "Most Recent" -> title.releaseDate.take(4).ifEmpty { "Unknown year" }
                    else -> ""
                }
                if (previous != heading) add(GridItem(null, heading))
                previous = heading
                add(GridItem(title))
            }
        }
        val entries = rows(items).toMutableList()
        val grid = RecyclerView(requireContext()).apply { tag = "titleGrid" }
        val manager = object : androidx.recyclerview.widget.GridLayoutManager(requireContext(), 4) {
            override fun calculateExtraLayoutSpace(state: RecyclerView.State, extraLayoutSpace: IntArray) {
                extraLayoutSpace[0] = height / 2
                extraLayoutSpace[1] = height
            }
        }
        manager.spanSizeLookup = object : androidx.recyclerview.widget.GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(position: Int) = if (entries[position].title == null) 4 else 1
        }.apply { isSpanIndexCacheEnabled = true; isSpanGroupIndexCacheEnabled = true }
        grid.layoutManager = manager
        grid.itemAnimator = null
        grid.adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun getItemCount() = entries.size
            override fun getItemViewType(position: Int) = if (entries[position].title == null) 1 else 0
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
                val view = if (viewType == 0) TitleCard(gridCardWidth) else label("", 18f)
                view.layoutParams = RecyclerView.LayoutParams(-1, -2)
                return object : RecyclerView.ViewHolder(view) {}
            }
            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                val entry = entries[position]
                if (entry.title != null) (holder.itemView as TitleCard).bind(entry.title)
                else (holder.itemView as TextView).text = entry.heading
            }
        }
        if (feed != null) {
            suspend fun insert(fresh: List<KidTitle>) {
                if (mode.isBlank()) {
                    val start = entries.size
                    entries.addAll(fresh.map { GridItem(it) })
                    grid.adapter?.notifyItemRangeInserted(start, fresh.size)
                    return
                }
                val old = entries.toList()
                val (updated, changes) = withContext(Dispatchers.Default) {
                    val sorted = rows(model.sorted(old.mapNotNull { it.title } + fresh, mode))
                    val diff = androidx.recyclerview.widget.DiffUtil.calculateDiff(object : androidx.recyclerview.widget.DiffUtil.Callback() {
                        override fun getOldListSize() = old.size
                        override fun getNewListSize() = sorted.size
                        override fun areItemsTheSame(i: Int, j: Int) = old[i].key == sorted[j].key
                        override fun areContentsTheSame(i: Int, j: Int) = old[i] == sorted[j]
                    })
                    sorted to diff
                }
                val focus = grid.findFocus()?.tag as? KidTitle
                val top = grid.findFocus()?.top ?: 0
                entries.clear()
                entries.addAll(updated)
                changes.dispatchUpdatesTo(requireNotNull(grid.adapter))
                if (focus != null) manager.scrollToPositionWithOffset(entries.indexOfFirst { it.title == focus }, top)
            }
            var next = 1
            var loading = false
            val seen = items.mapTo(mutableSetOf(), KidTitle::key)
            fun append() {
                if (loading || next == 0 || !grid.isAttachedToWindow) return
                loading = true
                viewLifecycleOwner.lifecycleScope.launch {
                    try {
                        if (feed.path == "search/multi") kotlinx.coroutines.delay(300)
                        do {
                            if (!grid.isAttachedToWindow) break
                            val result = model.loadPage(feed, next)
                            if (!grid.isAttachedToWindow) break
                            next = result.next
                            val start = entries.size
                            val fresh = result.titles.filter {
                                (initial == null || model.titleInitial(it) == initial) && seen.add(it.key)
                            }
                            if (fresh.isNotEmpty()) {
                                insert(fresh)
                                grid.visibility = View.VISIBLE
                                if (feed.path == "search/multi") status.text = "Search · ${model.query}"
                                if (start == 0 && pendingGridFocus) focusFirstTitle(grid)
                            }
                        } while (next != 0 && entries.size - manager.findLastVisibleItemPosition() < 16)
                    } catch (_: java.io.IOException) {
                        if (grid.isAttachedToWindow) status.text = "Couldn’t load more titles"
                    } catch (_: org.json.JSONException) {
                        if (grid.isAttachedToWindow) status.text = "Incomplete catalog page"
                    } finally { loading = false }
                }
            }
            grid.addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrolled(view: RecyclerView, dx: Int, dy: Int) {
                    if (entries.size - manager.findLastVisibleItemPosition() < 16) append()
                }
            })
            grid.post { append() }
        }
        parent.addView(grid, remainingSpace())
        if (entries.isEmpty()) grid.visibility = View.GONE
        if (!restoreTitleMenuGridFocus(grid, entries)) focusFirstTitle(grid)
    }
    private fun artwork(image: ImageView, url: String?) {
        Glide.with(image).load(KidArtwork.source(url)).dontAnimate().into(image)
    }

    private fun titleCaption() = label("", 15f).apply {
        setTypeface(null, Typeface.BOLD)
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
        gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        setPadding(dp(4), dp(8), dp(4), dp(2))
        background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Color.TRANSPARENT, Color.BLACK))
        visibility = View.INVISIBLE
    }

    private inner class TitleCard(width: Int) : LinearLayout(requireContext()) {
        private val caption = titleCaption()
        private val name = label("", 16f).apply { gravity = Gravity.CENTER }
        private val art = ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        init {
            gravity = Gravity.CENTER
            isFocusable = true
            isClickable = true
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = focusBackground()
            foreground = cardOutline()
            val frame = FrameLayout(context).apply { background = tile(ink); clipToOutline = true }
            frame.addView(name, -1, -1)
            frame.addView(art, -1, -1)
            frame.addView(caption, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
            addView(frame, dp(width - 8), dp((width - 8) * 9 / 16))
            setOnFocusChangeListener { _, focused ->
                caption.visibility = if (focused) View.VISIBLE else View.INVISIBLE
                if (focused) (tag as? KidTitle)?.let { warmBackdrop(it) }
            }
            setOnClickListener { (tag as? KidTitle)?.let { openTitle(it) } }
            titleKeys(this)
            attachTitleOptions(this) { tag as? KidTitle }
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            // RecyclerView may reattach a cached holder without binding it.
            val title = tag as? KidTitle ?: return
            if (art.drawable == null) {
                val choices = model.artworkChoices(title, false)
                if (choices.isNotEmpty()) KidArtwork.bindTitle(art, choices, false)
            }
        }

        fun bind(title: KidTitle) {
            if (tag === title && art.drawable != null) return
            tag = title
            name.text = title.name
            caption.text = title.name
            contentDescription = title.name
            val choices = model.artworkChoices(title, false)
            KidArtwork.bindTitle(art, choices, false)
            if (choices.isEmpty()) viewLifecycleOwner.lifecycleScope.launch {
                val url = try { KidDiscovery.titleArt(title.key) } catch (_: java.io.IOException) { null }
                if (url != null && tag === title) KidArtwork.bind(art, url)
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

    private fun closeDetailPage() {
        availabilityCheck?.cancel()
        job?.cancel()
        stage.findViewWithTag<View>("detailPage")?.let(stage::removeView)
        stage.getChildAt(0).visibility = View.VISIBLE
        returnToHero = null
        showStatus = null
        model.closeDetail()
    }

    private var backdropJob: Job? = null
    private var warmingKey: String? = null
    private var carouselKey: String? = null

    private fun warmBackdrop(title: KidTitle, immediately: Boolean = false) {
        if (warmingKey == title.key && backdropJob?.isActive == true) return
        backdropJob?.cancel()
        warmingKey = null
        val url = model.detailBackdrop(title) ?: return
        val app = requireContext().applicationContext
        backdropJob = viewLifecycleOwner.lifecycleScope.launch {
            if (!immediately) kotlinx.coroutines.delay(120)
            warmingKey = title.key
            KidArtwork.prepare(app, url, hero = true)
        }
    }

    private fun hero(title: KidTitle, name: String, backdrop: String?): Pair<FrameLayout, LinearLayout> {
        browseFocus = stage.findFocus()
        stage.getChildAt(0).visibility = View.GONE
        browseBack.isEnabled = true
        val layer = FrameLayout(requireContext()).apply { setBackgroundColor(ink) }
        layer.tag = "detailPage"
        stage.addView(layer)
        val hero = FrameLayout(requireContext())
        layer.addView(hero)
        val artwork = ImageView(requireContext()).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        hero.addView(artwork, -1, -1)
        val artUrl = if (backdrop?.startsWith("/") == true) "https://image.tmdb.org/t/p/w1280$backdrop" else backdrop
        val carousel = carouselKey == title.key
        val preview = model.artworkChoices(title, carousel).firstOrNull()
        KidArtwork.bindBackdrop(artwork, artUrl ?: model.detailBackdrop(title) ?: preview, preview, carousel)
        hero.addView(View(requireContext()).apply {
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Color.argb(235,18,33,54), Color.argb(175,18,33,54), Color.TRANSPARENT))
        }, -1, -1)
        val info = column().apply { setPadding(dp(40), 0, dp(20), dp(24)) }
        hero.addView(info, FrameLayout.LayoutParams(dp(420), -2, Gravity.BOTTOM or Gravity.START))
        info.addView(label(name, 36f).apply { setTypeface(null, Typeface.BOLD) })
        return layer to info
    }

    private fun titleFormatLabel(title: KidTitle): String = with(model.contentOf(title)) {
        (listOf(format.caption) + tags.map { it.caption }).joinToString(" · ")
    }

    private fun moviePage(title: KidTitle, movie: TMDb3.Movie.Detail) {
        val (_, info) = hero(title, movie.title, movie.backdropPath ?: movie.posterPath)
        val rating = model.rating(movie)
        info.addView(label(listOfNotNull(movie.releaseDate?.take(4)?.ifBlank { null }, rating, titleFormatLabel(title)).joinToString(" · "), 15f))
        info.addView(label(movie.overview.orEmpty(), 16f).apply { maxLines = 5 })
        val notice = label("", 14f)
        showStatus = notice
        info.addView(notice)
        val type = Video.Type.Movie(movie.id.toString(), movie.title, movie.releaseDate.orEmpty(),
            movie.posterPath?.w500.orEmpty(), movie.imdbId, movie.originalTitle)
        checkAvailability(type, type.id)
        val actions = LinearLayout(requireContext())
        info.addView(actions)
        val primary = button("Play") { play(title, type) }
        actions.addView(primary)
        actions.addView(button("Restart") { play(title, type, true) })
        primary.requestFocus()
        request {
            if (model.hasProgress(type.id)) primary.text = "Continue"
        }
    }

    private fun showPage(title: KidTitle, tv: TMDb3.Tv.Detail) {
        val (layer, info) = hero(title, tv.name, tv.backdropPath ?: tv.posterPath)
        val hero = layer.getChildAt(0)
        val available = model.availableSeasons(tv)
        val rating = model.rating(tv)
        val seasonCount = if (available.size == 1) "1 Season" else "${available.size} Seasons"
        info.addView(label(listOfNotNull(tv.firstAirDate?.take(4)?.ifBlank { null }, seasonCount, rating, titleFormatLabel(title)).joinToString(" · "), 15f))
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
        val episodes = RecyclerView(requireContext()).apply {
            setPadding(dp(12), 0, 0, 0)
            layoutManager = LinearLayoutManager(context)
            itemAnimator = null
        }
        panes.addView(ScrollView(requireContext()).apply { addView(seasons) }, dp(165), -1)
        panes.addView(episodes, LinearLayout.LayoutParams(0, -1, 1f))
        val series = Video.Type.Episode.TvShow(tv.id.toString(), tv.name, tv.posterPath?.w500,
            tv.backdropPath?.w500, tv.firstAirDate, tv.externalIds?.imdbId, tv.originalName)
        fun episodeType(season: TMDb3.Season, episode: TMDb3.Episode) =
            Video.Type.Episode(episode.id.toString(), episode.episodeNumber, episode.name,
                episode.stillPath?.w500, episode.overview, series, Video.Type.Episode.Season(season.seasonNumber, season.name))

        fun startEpisode(season: TMDb3.Season, episode: TMDb3.Episode, restart: Boolean = false) {
            model.seasonNumber = season.seasonNumber
            play(title, episodeType(season, episode), restart)
        }

        fun loadSeason(season: TMDb3.Season) {
            for (i in available.indices) (seasons.getChildAt(i) as? LinearLayout)?.getChildAt(1)?.isActivated = available[i] == season
            if (model.seasonNumber == season.seasonNumber && episodes.adapter != null) return
            model.seasonNumber = season.seasonNumber
            episodes.adapter = null
            notice.text = "${season.name} · Loading episodes…"
            request {
                val list = model.episodesFor(tv.id, season)
                notice.text = "${season.name} · ${list.size} episodes"
                val stillCounts = list.mapNotNull { it.stillPath }.groupingBy { it }.eachCount()
                val names = list.groupingBy { EpisodeArtwork.key(it.name) }.eachCount()
                val urls = list.map { episode ->
                    val path = episode.stillPath?.takeIf { stillCounts[it] == 1 && it != tv.backdropPath && it != tv.posterPath && it != season.posterPath }
                    path?.w500 ?: if (names[EpisodeArtwork.key(episode.name)] == 1) model.episodeImage(tv.id, episode) else null
                }.toMutableList()
                class EpisodeCard(val row: LinearLayout) : RecyclerView.ViewHolder(row) {
                    val number = label("", 17f).apply { gravity = Gravity.CENTER }
                    val still = ImageView(row.context).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
                    val name = label("", 17f)
                    val overview = label("", 14f)
                    init {
                        row.isFocusable = true
                        row.setOnKeyListener { _, key, event ->
                            if (event.action != KeyEvent.ACTION_DOWN) false else when (key) {
                                KeyEvent.KEYCODE_DPAD_LEFT -> {
                                    val index = available.indexOfFirst { it.seasonNumber == model.seasonNumber }
                                    (seasons.getChildAt(index) as? ViewGroup)?.getChildAt(1)?.requestFocus()
                                    true
                                }
                                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                                    focusItem(episodes, bindingAdapterPosition + if (key == KeyEvent.KEYCODE_DPAD_UP) -1 else 1)
                                    true
                                }
                                KeyEvent.KEYCODE_DPAD_RIGHT -> true
                                else -> false
                            }
                        }
                        row.gravity = Gravity.CENTER_VERTICAL
                        row.background = StateListDrawable().apply {
                            addState(intArrayOf(android.R.attr.state_focused), tile(Color.rgb(34, 114, 109)))
                            addState(intArrayOf(), tile(ink))
                        }
                        row.setPadding(dp(6), dp(4), dp(6), dp(4))
                        row.addView(FrameLayout(row.context).apply { addView(number); addView(still) }, dp(142), dp(80))
                        row.addView(column().apply { setPadding(dp(12), 0, 0, 0); addView(name); addView(overview) })
                        row.setOnClickListener { list.getOrNull(bindingAdapterPosition)?.let { startEpisode(season, it) } }
                    }
                }
                val adapter = object : RecyclerView.Adapter<EpisodeCard>() {
                    override fun getItemCount() = list.size
                    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
                        EpisodeCard(LinearLayout(parent.context))
                    override fun onBindViewHolder(holder: EpisodeCard, position: Int) {
                        val episode = list[position]
                        holder.number.text = "S${season.seasonNumber} · E${episode.episodeNumber}"
                        holder.name.text = "${episode.episodeNumber}. ${episode.name.orEmpty()}"
                        holder.overview.text = episode.overview.orEmpty()
                        artwork(holder.still, urls[position])
                    }
                }
                episodes.adapter = adapter
                val missing = list.indices.filter { urls[it] == null }
                if (missing.isNotEmpty()) {
                    val images = model.episodeImages(tv, season, missing.map(list::get))
                    for (position in missing) images[list[position].episodeNumber]?.let {
                        urls[position] = it
                        adapter.notifyItemChanged(position)
                    }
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
            episodes.adapter = null
            hero.visibility = View.GONE
            browser.visibility = View.VISIBLE
            showStatus = notice
            val index = available.indexOfFirst { it.seasonNumber == model.seasonNumber }.coerceAtLeast(0)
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
                val choice = model.episodeChoice(tv, available)
                if (choice == null) { heroStatus.text = "No episodes available"; return@request }
                val (season, episode, buttonText, remaining) = choice
                model.seasonNumber = season.seasonNumber
                episodeTitle.text = "S${season.seasonNumber} E${episode.episodeNumber} · ${episode.name.orEmpty()}"
                synopsis.text = episode.overview?.takeIf { it.isNotBlank() } ?: tv.overview
                heroStatus.text = if (remaining > 0) "${(remaining + 59999) / 60000} min remaining" else ""
                checkAvailability(episodeType(season, episode), episode.id.toString())
                primary.text = buttonText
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
        tabs.forEachIndexed { index, tab ->
            tab.setOnKeyListener { _, key, event ->
                if (event.action != KeyEvent.ACTION_DOWN) false else when (key) {
                    KeyEvent.KEYCODE_DPAD_UP -> { if (index == 0) openHero() else tabs[index - 1].requestFocus(); true }
                    KeyEvent.KEYCODE_DPAD_DOWN -> { tabs.getOrNull(index + 1)?.requestFocus(); true }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> { focusItem(episodes, 0); true }
                    KeyEvent.KEYCODE_DPAD_LEFT -> true
                    else -> false
                }
            }
        }
        openHero()
    }

    private var busyPanel: FrameLayout? = null
    private var actionFocus: View? = null
    private var openingTitle = false

    private fun showBusy(message: String) {
        val root = requireView() as FrameLayout
        actionFocus = root.findFocus()
        val overlay = FrameLayout(requireContext()).apply {
            isFocusableInTouchMode = true
            isClickable = true
            setBackgroundColor(Color.argb(168, 9, 20, 35))
            contentDescription = message
            setOnKeyListener { _, key, _ -> key != KeyEvent.KEYCODE_BACK }
        }
        val pill = LinearLayout(requireContext()).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = tile(ink).apply { setStroke(dp(2), mint) }
            setPadding(dp(22), dp(14), dp(22), dp(14))
            addView(ProgressBar(context).apply { indeterminateTintList = ColorStateList.valueOf(mint) }, dp(32), dp(32))
            addView(label(message, 20f).apply { setPadding(dp(14), 0, 0, 0) })
        }
        overlay.addView(pill, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        busyPanel = overlay
        root.addView(overlay)
        overlay.requestFocus()
        android.util.Log.i("KidFlix", if (openingTitle) "Title loading start" else "Source loading start")
    }

    private fun hideBusy(restoreFocus: Boolean = true) {
        val overlay = busyPanel ?: return
        busyPanel = null
        android.util.Log.i("KidFlix", if (openingTitle) "Title loading end" else "Source loading end")
        openingTitle = false
        (overlay.parent as? ViewGroup)?.removeView(overlay)
        if (restoreFocus) actionFocus?.takeIf { it.isShown && it.isAttachedToWindow }?.requestFocus()
        actionFocus = null
    }

    private fun openTitle(title: KidTitle, carousel: Boolean = false) {
        if (busyPanel != null) return
        carouselKey = title.key.takeIf { carousel }
        warmBackdrop(title, immediately = true)
        openingTitle = true
        showBusy("Opening ${title.name}…")
        if (!model.select(title)) hideBusy()
    }

    private var availabilityCheck: Job? = null
    private fun checkAvailability(type: Video.Type, id: String) {
        availabilityCheck?.cancel()
        availabilityCheck = viewLifecycleOwner.lifecycleScope.launch {
            val result = prefetch(type, id)?.first { it.finished || it.servers.isNotEmpty() }
            if (result?.confirmedMissing == true && busyPanel == null) {
                showStatus?.text = "No playable source found. Select Play to retry."
            }
        }
    }

    private fun prefetch(type: Video.Type, id: String, playing: Boolean = false) =
        com.streamflixreborn.streamflix.utils.UserPreferences.currentProvider?.let {
            if (playing) com.streamflixreborn.streamflix.utils.ServerAvailability.playback(it, id, type)
            else com.streamflixreborn.streamflix.utils.ServerAvailability.prefetch(it, id, type)
        }

    private fun play(title: KidTitle, type: Video.Type, restart: Boolean = false) {
        if (busyPanel != null || !model.canPlay(title)) return
        availabilityCheck?.cancel()
        showStatus?.text = ""
        showBusy("Searching for playback source…")
        val panel = busyPanel
        request {
            try {
                val id = if (type is Video.Type.Episode) type.id else title.id.toString()
                val discovery = prefetch(type, id, playing = true)
                val result = discovery?.first { it.finished || it.servers.isNotEmpty() }
                if (busyPanel !== panel || !model.canPlay(title)) return@request
                val server = result?.servers?.firstOrNull()
                if (server == null) {
                    (showStatus ?: status).text = if (result?.confirmedMissing == true || result?.availability ==
                        com.streamflixreborn.streamflix.utils.ServerAvailability.Availability.NO_ELIGIBLE_MEDIA)
                        "No playable source returned. Select Play to retry."
                    else "Couldn’t load ${title.name} right now. Select Play to retry."
                    return@request
                }
                val args = Bundle().apply {
                    putString("id", id)
                    putString("title", title.name)
                    putString("subtitle", if (type is Video.Type.Episode) "S${type.season.number} E${type.number} · ${type.title.orEmpty()}" else "")
                    putBoolean("restartFromBeginning", restart)

                    putParcelable("videoType", type)
                }
                findNavController().navigate(R.id.player, args)
            } finally {
                if (busyPanel === panel) hideBusy()
            }
        }
    }
}
