package com.streamflixreborn.streamflix.kids

import androidx.core.view.doOnPreDraw
import android.widget.*
import kotlinx.coroutines.flow.first
import androidx.core.widget.doAfterTextChanged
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
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import com.bumptech.glide.Glide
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
                        nextChunk = null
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
        scroll = ScrollView(requireContext()).apply {
            addView(body)
            setOnScrollChangeListener { _: View, _: Int, _: Int, _: Int, _: Int ->
                for (i in 0 until body.childCount) (body.getChildAt(i) as? RecyclerView)?.let(::activateShelf)
                checkScrollEnd()
            }
        }
        content.addView(scroll)
        stage.addView(content)
        return FrameLayout(requireContext()).apply { addView(shell) }
    }

    private data class SectionView(val views: List<View>, val sort: String, val more: (() -> Unit)?)
    private var heroLoad: Job? = null
    private var startup: Job? = null
    private val sections = mutableMapOf<Destination, SectionView>()
    private var sectionPages: KidFlixViewModel.BrowsePages? = null
    private fun navigate(entry: Destination) {
        val previous = model.destination
        if (!model.canGoBack && !detailOpen && previous == entry && model.pages != null) {
            destinations[entry]?.requestFocus()
            return
        }
        rememberSection()
        model.navigate(entry)
        home()
    }
    private fun rememberSection() {
        if (model.destination == Destination.HOME && homeExpansion?.isActive == true) return
        if (!model.canGoBack && model.destination in listOf(Destination.HOME, Destination.MOVIES, Destination.SHOWS, Destination.CHANNELS, Destination.APPS) && sectionPages === model.pages) {
            sections[model.destination] = SectionView((0 until body.childCount).map(body::getChildAt), model.sort, nextChunk)
        }
    }
    private fun focusContent() {
        if (model.destination == Destination.HOME && model.collection == null && body.findViewWithTag<View>("featured") != null) body.findViewWithTag<View>("featured").requestFocus()
        else if (model.destination == Destination.SEARCH) searchField.requestFocus()
        else body.post { body.requestFocus(View.FOCUS_FORWARD) }
    }
    private lateinit var searchField: EditText
    private var resettingSearch = false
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

    private var homeExpansion: Job? = null
    private var showStatus: TextView? = null
    private var returnToHero: (() -> Unit)? = null
    private var browseFocus: View? = null
    private lateinit var browseBack: OnBackPressedCallback

    private val detailOpen get() = model.detail.value is KidDetail.Film || model.detail.value is KidDetail.Series

    private val browseFocusListener = android.view.ViewTreeObserver.OnGlobalFocusChangeListener { _, _ ->
        browseBack.isEnabled = detailOpen || model.canGoBack || body.hasFocus()
    }

    override fun onViewCreated(view: View, state: Bundle?) {
        browseBack = object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() {
                if (!detailOpen) {
                    if (model.canGoBack) navigate(model.destination)
                    else if (!body.hasFocus()) navigate(Destination.HOME)
                    destinations[model.destination]?.requestFocus()
                    return
                }
                returnToHero?.let { it(); return }
                job?.cancel()
                val frame = requireView() as FrameLayout
                frame.removeViewAt(1)
                frame.getChildAt(0).visibility = View.VISIBLE
                model.closeDetail()
                showStatus = null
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
        if (!detailOpen && startup?.isActive != true) destinations[model.destination]?.requestFocus()
        model.detail.observe(viewLifecycleOwner) { detail ->
            when (detail) {
                is KidDetail.Film -> moviePage(detail.title, detail.movie)
                is KidDetail.Series -> showPage(detail.title, detail.show)
                KidDetail.Failed -> status.text = "Couldn’t load this title. Select it to retry."
                null -> Unit
            }
        }
    }
    override fun onDestroyView() {
        nextChunk = null
        view?.viewTreeObserver?.removeOnGlobalFocusChangeListener(browseFocusListener)
        job?.cancel()
        showStatus = null
        browseFocus = null
        returnToHero = null
        destinations.clear()
        sections.clear()
        sectionPages = null
        super.onDestroyView()
    }
    private fun home() {
        if (model.pages == null) {
            if (startup?.isActive == true) return
            job?.cancel()
            val frame = requireView() as FrameLayout
            val intro = frame.findViewWithTag<View>("startup") ?: label("KidFlix", 52f).apply {
                tag = "startup"
                gravity = Gravity.CENTER
                setTypeface(null, Typeface.BOLD)
                setBackgroundColor(ink)
                isFocusable = true
                isClickable = true
                setOnKeyListener { _, key, _ -> key != KeyEvent.KEYCODE_BACK }
                frame.addView(this, -1, -1)
                requestFocus()
            }
            val dismiss = Runnable {
                if (intro.parent === frame) frame.removeView(intro)
            }
            val deadline = android.os.SystemClock.uptimeMillis() + 3500L
            frame.postDelayed(dismiss, 3500L)
            startup = viewLifecycleOwner.lifecycleScope.launch {
                try {
                    model.awaitCatalog()
                    home()
                    kotlinx.coroutines.withTimeoutOrNull((deadline - android.os.SystemClock.uptimeMillis()).coerceAtLeast(0L)) { heroLoad?.join() }
                    frame.doOnPreDraw {
                        dismiss.run()
                        destinations[model.destination]?.requestFocus()
                    }
                    model.warmRemaining()
                } finally {
                    if (!isActive) { frame.removeCallbacks(dismiss); dismiss.run() }
                }
            }
            return
        }
        nextChunk = null
        job?.cancel()
        model.resetBrowse()
        if (searchField.text.isNotEmpty()) {
            resettingSearch = true
            searchField.text.clear()
            resettingSearch = false
        }
        body.removeAllViews()
        scroll.scrollTo(0, 0)
        destinations.forEach { (entry, item) -> item.isSelected = entry == model.destination }
        status.text = model.channel ?: model.destination.caption
        browseBack.isEnabled = model.canGoBack
        homeExpansion?.cancel()
        searchField.visibility = if (model.destination == Destination.SEARCH) View.VISIBLE else View.GONE
        status.visibility = if (model.destination == Destination.HOME && model.collection == null) View.GONE else View.VISIBLE
        if (sectionPages !== model.pages) {
            sections.clear()
            sectionPages = model.pages
        }
        model.channel?.let { channelPage(it); return }
        sections.remove(model.destination)?.let { cached ->
            model.sort = cached.sort
            cached.views.forEach { body.addView(it) }
            cached.more?.let { onScrollEnd(it) }
            return
        }
        when (model.destination) {
            Destination.HOME -> renderHome()
            Destination.SHOWS, Destination.MOVIES -> {
                val movie = model.destination == Destination.MOVIES
                val tabs = titleRow(singleStep = true)
                val grids = FrameLayout(requireContext())
                var activeGrid: LinearLayout? = null
                val cachedTabs = mutableMapOf<String, Pair<LinearLayout, (() -> Unit)?>>()
                var alphabetAction: (() -> Unit)? = null
                var alphabetCaption = "Choose letter"
                val letters = button("Choose letter") { alphabetAction?.invoke() }
                body.addView(tabs)
                body.addView(letters)
                body.addView(grids)
                fun display(mode: String) {
                    val shown = activeGrid
                    if (shown?.tag == mode) return
                    val grid = column().apply { tag = mode }
                    if (shown != null) cachedTabs[model.sort] = shown to nextChunk
                    shown?.visibility = View.GONE
                    model.sort = mode
                    for (i in 0 until tabs.childCount) tabs.getChildAt(i).isSelected = tabs.getChildAt(i).tag == mode
                    nextChunk = null
                    letters.visibility = if (mode == "Alphabetical") View.VISIBLE else View.GONE
                    letters.text = alphabetCaption
                    val cached = cachedTabs.remove(mode)
                    if (cached != null) {
                        activeGrid = cached.first
                        cached.first.visibility = View.VISIBLE
                        cached.second?.let { onScrollEnd(it) }
                        return
                    }
                    activeGrid = grid
                    grids.addView(grid)
                    var initial: String? = null
                    val ordered = model.pages!!.tabs.getValue(movie to mode)
                    fun draw() {
                        nextChunk = null
                        grid.removeAllViews()
                        val items = initial?.let { model.pages!!.letters[movie]?.get(it).orEmpty() } ?: ordered
                        browseGrid(grid, items, mode)
                        if (initial != null && items.isEmpty()) grid.addView(label("No titles under $initial", 16f))
                    }
                    if (mode == "Alphabetical") alphabetAction = {
                        val options = listOf("All", "#") + ('A'..'Z').map(Char::toString)
                        AlertDialog.Builder(requireContext()).setTitle("Choose letter")
                            .setSingleChoiceItems(options.toTypedArray(), options.indexOf(initial ?: "All")) { dialog, index ->
                                dialog.dismiss()
                                nextChunk = null
                                initial = options[index].takeUnless { it == "All" }
                                alphabetCaption = initial ?: "Choose letter"
                                letters.text = alphabetCaption
                                scroll.scrollTo(0, 0)
                                draw()
                                grid.requestFocus(View.FOCUS_FORWARD)
                            }.show()
                    }
                    draw()
                }
                for (mode in model.modes) {
                    tabs.addView(button(mode) { display(mode) }.apply {
                        tag = mode
                        setOnFocusChangeListener { _, focused -> if (focused && model.sort != mode) display(mode) }
                    })
                }
                display(model.sort)
            }
            Destination.CHANNELS -> channelCards()
            Destination.APPS -> appCards(body)
            Destination.SEARCH -> Unit
            Destination.SETTINGS -> {
                body.addView(button("Hidden titles") { settings(0) })
                body.addView(button("TMDb API key") { settings(1) })
            }
        }
    }

    private fun renderHome() {
        homeExpansion = viewLifecycleOwner.lifecycleScope.launch {
            val pages = model.pages ?: return@launch
            val catalog = pages.catalog
            featured(pages.highlights)
            val watching = column()
            val again = column()
            body.addView(watching)
            body.addView(again)
            launch { continueWatching(watching, again, catalog.associateBy { it.key }) }
            kotlinx.coroutines.android.awaitFrame()
            addShelf("Newest Releases", catalog)
            for ((genre, items) in pages.genres) {
                kotlinx.coroutines.android.awaitFrame()
                addShelf(genre, items)
            }
            for ((section, preview) in pages.shelves) {
                if (preview.isEmpty()) continue
                kotlinx.coroutines.android.awaitFrame()
                body.addView(label(section.label, 20f))
                feedRow(preview.take(20), section)
            }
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
        val fallback = label("", 32f).apply { gravity = Gravity.CENTER }
        panel.addView(fallback, -1, -1)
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
            val bitmap = model.heroImage(title)
            heroLoad?.cancel()
            if (bitmap != null || image.drawable == null) image.setImageBitmap(bitmap)
            heroLoad = viewLifecycleOwner.lifecycleScope.launch {
                model.loadHero(title)?.let { image.setImageBitmap(it); fallback.text = "" }
            }
            fallback.text = if (bitmap == null) title.name else ""
            for (position in items.indices) {
                dots.getChildAt(position).background = tile(if (position == index) Color.WHITE else Color.GRAY)
            }
        }
        panel.setOnKeyListener { _, key, event ->
            if (key != KeyEvent.KEYCODE_DPAD_LEFT && key != KeyEvent.KEYCODE_DPAD_RIGHT) false
            else {
                if (event.action == KeyEvent.ACTION_DOWN) {
                    if (key == KeyEvent.KEYCODE_DPAD_LEFT && index == 0) destinations[model.destination]?.requestFocus()
                    else show(index + if (key == KeyEvent.KEYCODE_DPAD_RIGHT) 1 else -1)
                }
                true
            }
        }
        panel.setOnClickListener { model.select(items[index]) }
        row.addView(panel, -1, (dp(resources.configuration.screenWidthDp - 172) * 9 / 16))
        panel.addOnLayoutChangeListener { view, left, _, right, _, oldLeft, _, oldRight, _ ->
            if (right - left != oldRight - oldLeft) {
                val height = (right - left - view.paddingLeft - view.paddingRight) * 9 / 16 + view.paddingTop + view.paddingBottom
                if (height > 0 && height != view.layoutParams.height) view.layoutParams = view.layoutParams.apply { this.height = height }
            }
        }
        panel.addView(dots, FrameLayout.LayoutParams(-1, dp(20), Gravity.BOTTOM))
        body.addView(row)
        show(0)
    }

    private fun collectionPage(name: String, items: List<KidTitle>) {
        rememberSection()
        nextChunk = null
        homeExpansion?.cancel()
        model.openCollection(name, items)
        body.removeAllViews()
        status.visibility = View.VISIBLE
        status.text = name
        scroll.scrollTo(0,0)
        pagedGrid(body, items.filterNot { model.isHidden(it.key) })
        browseBack.isEnabled = true
        focusContent()
    }

    private fun pagedGrid(parent: LinearLayout, items: List<KidTitle>, offset: Int = 0) {
        titleGrid(parent, items.drop(offset).take(48))
        if (items.size > offset + 48) onScrollEnd { pagedGrid(parent, items, offset + 48) }
    }

    private fun feedRow(initial: List<KidTitle>, section: Shelf? = null, parent: LinearLayout = body, moreAction: (() -> Unit)? = null) {
        val items = initial
        val list = object : RecyclerView(requireContext()) {
            override fun focusSearch(focused: View, direction: Int): View? {
                val target = super.focusSearch(focused, direction)
                if (direction == View.FOCUS_LEFT || direction == View.FOCUS_RIGHT) {
                    if (target == null || findContainingItemView(target) == null) return if (direction == View.FOCUS_LEFT) destinations[model.destination] ?: focused else focused
                }
                return target
            }
        }
        val cards = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun getItemCount() = items.size + if (section == null && moreAction == null) 0 else 1
            override fun getItemViewType(position: Int) = if (position < items.size) 0 else 1
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
                val view = if (viewType == 0) TitleCard(cardWidth) else button("More") {
                    if (moreAction != null) moreAction() else open(section, "")
                }
                view.layoutParams = RecyclerView.LayoutParams(dp(cardWidth), dp(cardHeight + 8))
                return object : RecyclerView.ViewHolder(view) {}
            }
            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                items.getOrNull(position)?.let { (holder.itemView as TitleCard).bind(it) }
            }
        }
        list.layoutManager = LinearLayoutManager(requireContext(), RecyclerView.HORIZONTAL, false)
        list.isNestedScrollingEnabled = false
        list.itemAnimator = null
        list.setHasFixedSize(true)
        list.tag = { if (list.adapter == null) list.adapter = cards }
        list.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> activateShelf(list) }
        list.setOnFocusChangeListener { _, focused -> if (focused && list.adapter == null) list.adapter = cards }
        if (parent !== body) list.adapter = cards
        parent.addView(list, -1, dp(cardHeight + 8))
    }

    private fun activateShelf(row: RecyclerView) {
        if (row.adapter != null || row.height == 0) return
        val margin = maxOf(row.height, scroll.height)
        if (row.bottom >= scroll.scrollY - margin && row.top <= scroll.scrollY + scroll.height + margin) {
            (row.tag as? Function0<*>)?.invoke()
        }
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

    private fun addShelf(name: String, items: List<KidTitle>) {
        if (items.isEmpty()) return
        body.addView(label(name, 20f).apply {
            setTypeface(null, Typeface.BOLD)
            setPadding(0, dp(12), 0, dp(6))
        })
        feedRow(items.take(20), moreAction = { collectionPage(name, items) })
    }

    private fun channelPage(brand: String) {
        val titles = model.pages!!.channels[brand].orEmpty()
        val tabs = titleRow(singleStep = true)
        body.addView(tabs)
        val grid = column()
        body.addView(grid)
        fun display(movies: Boolean) {
            job?.cancel()
            nextChunk = null
            model.channelMovies = movies
            for (i in 0 until tabs.childCount) tabs.getChildAt(i).isSelected = tabs.getChildAt(i).tag == movies
            val items = titles.filter { it.shelf.movie == movies }
            grid.removeAllViews()
            browseGrid(grid, items)
            if (items.isEmpty()) grid.addView(label("No visible titles", 16f))
        }
        val types = titles.map { it.shelf.movie }.distinct().sorted().ifEmpty { listOf(false) }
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
        display(if (model.channelMovies in types) model.channelMovies else types.first())
    }

    private fun appCards(parent: LinearLayout) {
        val groups = model.pages!!.apps
        parent.addView(label("US streaming availability • JustWatch via TMDb", 14f))
        brandGrid(parent, groups.keys.sorted()) { name -> collectionPage(name, groups.getValue(name)) }
    }
    private fun channelCards(parent: LinearLayout = body) {
        val brands = model.pages!!.channels.keys.toList()
        brandGrid(parent, brands) { brand ->
            model.channelMovies = false
            rememberSection()
            model.channel = brand
            home()
            body.requestFocus(View.FOCUS_DOWN)
        }
    }

    private fun brandGrid(parent: LinearLayout, names: List<String>, selectBrand: (String) -> Unit) {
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
                val url = model.brandImages[name]
                if (url != null) {
                    val logo = ImageView(requireContext()).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
                    cell.addView(logo, LinearLayout.LayoutParams(-1, 0, 1f))
                    bindImage(logo, url)
                }
                cell.addView(label(name, 15f).apply { gravity = Gravity.CENTER })
                row.addView(cell, LinearLayout.LayoutParams(dp(width - 8), dp((width - 8) * 9 / 16)).apply {
                    setMargins(dp(4), dp(4), dp(4), dp(4))
                })
            }
            parent.addView(row)
        }
    }

    private suspend fun continueWatching(section: LinearLayout, again: LinearLayout, catalog: Map<String, KidTitle>) {
        val (visible, repeats) = withContext(Dispatchers.IO) { model.watchRows(catalog) }
        if (repeats.isNotEmpty()) {
            again.addView(label("Watch Again", 20f))
            feedRow(repeats.take(20), parent = again) { collectionPage("Watch Again", repeats) }
        }
        if (visible.isEmpty()) return
        section.addView(label("Continue Watching", 20f).apply { setTypeface(null, Typeface.BOLD) })
        feedRow(visible, parent = section)
        section.visibility = View.VISIBLE
    }

    private fun input(label: String, value: String, save: (String) -> Unit) {
        val field = EditText(requireContext()).apply { setSingleLine(); setText(value) }
        AlertDialog.Builder(requireContext()).setTitle(label).setView(field)
            .setNegativeButton("Cancel",null).setPositiveButton("OK") { _,_ -> save(field.text.toString().trim()) }.show()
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
        rememberSection()
        nextChunk = null
        status.visibility = View.VISIBLE
        job?.cancel()
        homeExpansion?.cancel()
        scroll.scrollTo(0, 0)
        browseBack.isEnabled = true
        model.search(selection, term)
    }
    private fun render() {
        val focused = body.findFocus()?.tag as? KidTitle
        val results = model.searchResults.value ?: return
        val resultLimit = results.limit
        val visible = results.titles
        status.text = (model.shelf?.label ?: "Search · ${model.query}") + if (visible.isEmpty()) " · No matching titles" else ""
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
        visible.take(resultLimit).chunked(4).forEachIndexed { i, batch ->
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
        val rows = (minOf(visible.size, resultLimit) + 3) / 4
        while (grid.childCount > rows) grid.removeViewAt(grid.childCount - 1)
        if (focused != null && body.findFocus()?.tag != focused) grid.findViewWithTag<View>(focused)?.requestFocus()
        if (visible.size > resultLimit) onScrollEnd { model.nextResults() }
    }

    private data class GridItem(val title: KidTitle?, val heading: String = "")
    private fun browseGrid(parent: LinearLayout, items: List<KidTitle>, mode: String = "") {
        val entries = buildList {
            var previous = ""
            for (title in items) {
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
        val grid = RecyclerView(requireContext())
        val manager = object : androidx.recyclerview.widget.GridLayoutManager(requireContext(), 4) {
            override fun calculateExtraLayoutSpace(state: RecyclerView.State, extraLayoutSpace: IntArray) {
                extraLayoutSpace[0] = height / 2
                extraLayoutSpace[1] = height
            }
        }
        manager.spanSizeLookup = object : androidx.recyclerview.widget.GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(position: Int) = if (entries[position].title == null) 4 else 1
        }.apply { isSpanIndexCacheEnabled = true }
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
        parent.addView(grid, -1, (scroll.height - dp(52)).coerceAtLeast(dp(160)))
        grid.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            if (grid.isShown) {
                val bounds = android.graphics.Rect()
                grid.getDrawingRect(bounds)
                body.offsetDescendantRectToMyCoords(grid, bounds)
                val available = scroll.height - bounds.top
                if (available > dp(120) && available != grid.layoutParams.height) {
                    grid.layoutParams = grid.layoutParams.apply { height = available }
                }
            }
        }
    }
    private fun titleGrid(parent: LinearLayout, visible: List<KidTitle>, mode: String = "", previous: KidTitle? = null) {
        val columns = 4
        val width = gridCardWidth
        val groups = visible.groupBy { title ->
            when (mode) {
                "Alphabetical" -> model.titleInitial(title)
                "Most Recent" -> title.releaseDate.take(4).ifEmpty { "Unknown year" }
                else -> ""
            }
        }
        val lastHeading = previous?.let { if (mode == "Alphabetical") model.titleInitial(it) else it.releaseDate.take(4).ifEmpty { "Unknown year" } }
        for ((heading, items) in groups) {
            if (heading.isNotEmpty() && heading != lastHeading) parent.addView(label(heading, 18f))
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
        model.cachedArtwork(url)?.let { file ->
            Glide.with(image).load(file).dontAnimate().into(image)
            return
        }
        viewLifecycleOwner.lifecycleScope.launch {
            val source: Any = try {
                model.artworkFile(url)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                url
            }
            if (image.tag == url) Glide.with(image).load(source).dontAnimate().into(image)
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

    private fun bindImage(view: ImageView, url: String?) {
        view.tag = url
        val cached = model.image(url)
        view.setImageBitmap(cached)
        if (cached != null || url == null) return
        viewLifecycleOwner.lifecycleScope.launch {
            val bitmap = model.loadImage(url)
            if (view.tag == url) view.setImageBitmap(bitmap)
        }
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
            val frame = FrameLayout(context).apply { background = tile(ink); clipToOutline = true }
            frame.addView(name, -1, -1)
            frame.addView(art, -1, -1)
            frame.addView(caption, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
            addView(frame, dp(width - 8), dp((width - 8) * 9 / 16))
            setOnFocusChangeListener { _, focused -> caption.visibility = if (focused) View.VISIBLE else View.GONE }
            setOnClickListener { model.select(tag as KidTitle) }
            setOnLongClickListener {
                val title = tag as KidTitle
                job?.cancel()
                model.hide(title)
                if (model.query.isNotEmpty() || model.shelf != null) {
                    val shelf = model.shelf
                    val query = model.query
                    job?.cancel()
                    job = viewLifecycleOwner.lifecycleScope.launch {
                        model.awaitCatalog()
                        model.search(shelf, query)
                    }
                } else home()
                true
            }
        }

        fun bind(title: KidTitle) {
            if (tag === title) return
            tag = title
            name.text = title.name
            caption.text = title.name
            contentDescription = title.name
            bindImage(art, model.artwork(title.key))
        }
    }

    private fun card(title: KidTitle, width: Int = cardWidth): View = TitleCard(width).apply { bind(title) }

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
        val rating = model.rating(movie)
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
            if (model.hasProgress(type.id)) primary.text = "Continue"
        }
    }

    private fun showPage(title: KidTitle, tv: TMDb3.Tv.Detail) {
        val (layer, info) = hero(tv.name, tv.backdropPath ?: tv.posterPath)
        val hero = layer.getChildAt(0)
        val available = model.availableSeasons(tv)
        val rating = model.rating(tv)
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
        fun startEpisode(season: TMDb3.Season, episode: TMDb3.Episode, restart: Boolean = false) {
            model.seasonNumber = season.seasonNumber
            play(title, Video.Type.Episode(episode.id.toString(), episode.episodeNumber, episode.name,
                episode.stillPath?.w500, episode.overview, series, Video.Type.Episode.Season(season.seasonNumber, season.name)), restart)
        }

        fun loadSeason(season: TMDb3.Season) {
            for (i in available.indices) (seasons.getChildAt(i) as? LinearLayout)?.getChildAt(1)?.isActivated = available[i] == season
            if (model.seasonNumber == season.seasonNumber && episodes.childCount > 0) return
            model.seasonNumber = season.seasonNumber
            episodes.removeAllViews()
            episodeScroll.scrollTo(0, 0)
            notice.text = "${season.name} · Loading episodes…"
            request {
                val list = model.episodesFor(tv.id, season)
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
                    val previewUrl = path?.w500 ?: model.episodeImage(tv.id, episode)
                    if (previewUrl == null) missing.add(episode to still) else artwork(still, previewUrl)
                    val summary = column().apply { setPadding(dp(12), 0, 0, 0) }
                    row.addView(summary)
                    summary.addView(label("${episode.episodeNumber}. ${episode.name.orEmpty()}", 17f))
                    summary.addView(label(episode.overview.orEmpty(), 14f))
                    row.setOnClickListener { startEpisode(season, episode) }
                    episodes.addView(row)
                }
                if (missing.isNotEmpty()) {
                    val images = model.episodeImages(tv, season, missing.map { it.first })
                    for ((episode, image) in missing) artwork(image, images[episode.episodeNumber])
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
        tabs.firstOrNull()?.setOnKeyListener { _, key, event ->
            if (key == android.view.KeyEvent.KEYCODE_DPAD_UP && event.action == android.view.KeyEvent.ACTION_DOWN) {
                openHero()
                true
            } else false
        }
        openHero()
    }

    private fun play(title: KidTitle, type: Video.Type, restart: Boolean = false) {
        if (model.isHidden(title.key)) return
        request {
            val id = if (type is Video.Type.Episode) type.id else title.id.toString()
            (showStatus ?: status).text = "Finding a playable source for ${title.name}…"
            val server = model.preferredServer(title, type)
            if (server == null) {
                (showStatus ?: status).text = "No playable source for ${title.name}. Select the title to try again."
                return@request
            }
            if (model.isHidden(title.key)) return@request
            val args = Bundle().apply {
                putString("id", id)
                putString("title", title.name)
                putString("subtitle", if (type is Video.Type.Episode) "S${type.season.number} E${type.number} · ${type.title.orEmpty()}" else "")
                putBoolean("restartFromBeginning", restart)
                putString("preferredServerName", server)
                putParcelable("videoType", type)
            }
            findNavController().navigate(R.id.player, args)
        }
    }
}
