package com.waqas.wateradmin

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import android.provider.Settings
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Switch
import com.waqas.wateradmin.data.WaterDriver
import com.waqas.wateradmin.data.WaterLogic
import com.waqas.wateradmin.data.ReportLogic
import com.waqas.wateradmin.data.WaterOrder
import com.waqas.wateradmin.data.WaterRemittance
import com.waqas.wateradmin.data.WaterProduct
import com.waqas.wateradmin.net.FirebaseClient
import com.waqas.wateradmin.net.FirebaseException
import com.waqas.wateradmin.notify.OrderAlerts
import com.waqas.wateradmin.notify.OrderWatchService
import com.waqas.wateradmin.ui.LocationHelper
import com.waqas.wateradmin.ui.Palette
import com.waqas.wateradmin.ui.ProductImage
import com.waqas.wateradmin.ui.addFull
import com.waqas.wateradmin.ui.addWeighted
import com.waqas.wateradmin.ui.card
import com.waqas.wateradmin.ui.column
import com.waqas.wateradmin.ui.dp
import com.waqas.wateradmin.ui.input
import com.waqas.wateradmin.ui.primaryButton
import com.waqas.wateradmin.ui.row
import com.waqas.wateradmin.ui.scrollOf
import com.waqas.wateradmin.ui.softButton
import com.waqas.wateradmin.ui.space
import com.waqas.wateradmin.ui.text
import com.waqas.wateradmin.ui.toast
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

// © 2026 وقاص عباس جاويش التوم — جميع الحقوق محفوظة.

/**
 * تطبيق تحكم مياه وقاص المعدنية: استقبال طلبات العملاء بتحديث
 * حي وتنبيه عند كل طلب جديد، تغيير حالات الطلبات، وإدارة
 * الأصناف إضافة وتعديلًا وحذفًا تنعكس فورًا في تطبيق المتجر.
 */
class MainActivity : Activity() {

    private lateinit var client: FirebaseClient
    private val executor = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())

    private var tab = TAB_ORDERS
    private var adminState = STATE_LOADING
    private var products: List<WaterProduct> = emptyList()
    private var orders: List<WaterOrder> = emptyList()
    private var drivers: List<WaterDriver> = emptyList()
    private var remittances: List<WaterRemittance> = emptyList()
    private var remittancesError = false
    private var reportMonthly = false
    private var reportAnchor = System.currentTimeMillis()
    private var remitDriverUid = ""
    private var remitAmount = ""
    private var remitNote = ""
    private var storeLat = 0.0
    private var storeLng = 0.0
    private var statusFilter: String? = null
    private var loadError: String? = null
    private var editingProduct: WaterProduct? = null
    private var editingProductId: String? = null
    private var showProductForm = false
    // خانات النموذج الحالية لحصاد نصها قبل أي إعادة رسم، حتى لو
    // لم يصل آخر حرف مكتوب إلى حالة المسودة بعد.
    private val currentInputs = mutableListOf<Pair<EditText, (String) -> Unit>>()
    private var showSplash = true
    private val knownOrderIds = mutableSetOf<String>()
    private var firstOrdersLoad = true

    // حالة خانات النماذج محفوظة خارج شجرة العرض حتى لا يمسحها
    // التحديث الدوري الذي يعيد رسم الشاشة أثناء الكتابة.
    private var authRegistering = false
    private var authEmail = ""
    private var authPassword = ""
    private var draftName = ""
    private var draftSize = ""
    private var draftPrice = ""
    private var draftDescription = ""
    private var draftImageUrl = ""
    private var draftImageData = ""
    private var draftIcon = "💧"
    private var draftAvailable = true

    private val poller = object : Runnable {
        override fun run() {
            // أثناء فتح نموذج منتج لا تحديث واجهة ولا بيانات إطلاقًا؛
            // خدمة الاستقبال والنغمة تعملان في الخلفية دون مس الواجهة،
            // وتُحدّث البيانات بعد إغلاق النموذج.
            if (adminState == STATE_ADMIN && !showProductForm) refresh(silent = true)
            handler.postDelayed(this, 8_000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        loadPersistentDraft()
        if (savedInstanceState != null) {
            authRegistering = savedInstanceState.getBoolean("authRegistering")
            authEmail = savedInstanceState.getString("authEmail") ?: ""
            draftName = savedInstanceState.getString("draftName") ?: ""
            draftSize = savedInstanceState.getString("draftSize") ?: ""
            draftPrice = savedInstanceState.getString("draftPrice") ?: ""
            draftDescription = savedInstanceState.getString("draftDescription") ?: ""
            draftImageUrl = savedInstanceState.getString("draftImageUrl") ?: draftImageUrl
            draftIcon = savedInstanceState.getString("draftIcon") ?: "💧"
            draftAvailable = savedInstanceState.getBoolean("draftAvailable", true)
            showProductForm = savedInstanceState.getBoolean("showProductForm")
            editingProductId = savedInstanceState.getString("editingProductId")
        }
        client = FirebaseClient(this)
        OrderAlerts.createChannels(this)
        if (intent?.getBooleanExtra(OrderAlerts.EXTRA_OPEN_ORDERS, false) == true) {
            tab = TAB_ORDERS
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 7)
        }
        render()
        checkAdminState()
        handler.postDelayed({
            showSplash = false
            render()
        }, 1_500L)
        handler.postDelayed(poller, 8_000L)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent?.getBooleanExtra(OrderAlerts.EXTRA_OPEN_ORDERS, false) == true) {
            if (!formOpen()) {
                tab = TAB_ORDERS
                render()
            }
            if (adminState == STATE_ADMIN && !showProductForm) refresh(silent = true)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 7 &&
            grantResults.firstOrNull() != PackageManager.PERMISSION_GRANTED
        ) {
            AlertDialog.Builder(this)
                .setTitle("إشعارات الطلبات متوقفة")
                .setMessage(
                    "لن تصلك نغمة الطلب القوية عند طلب عميل من تطبيق المتجر. " +
                        "فعّل الإشعارات من إعدادات الهاتف: التطبيقات ← " +
                        "وقاص – تحكم المياه ← الإشعارات ← السماح."
                )
                .setPositiveButton("فتح إعدادات التطبيق") { _, _ ->
                    openNotificationSettings()
                }
                .setNegativeButton("لاحقًا", null)
                .show()
        }
        if (requestCode == 22) {
            if (LocationHelper.hasPermission(this)) captureStoreLocation()
            else toast("لم يُسمح بالموقع؛ فعّل إذن الموقع لضبط موقع المتجر.")
        }
        render(background = true)
    }

    @Deprecated("deprecated")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        when (requestCode) {
            REQUEST_PRODUCT_GALLERY -> {
                val uri = data?.data
                if (uri == null) {
                    toast("لم تُختر صورة.")
                    return
                }
                toast("جارٍ تجهيز صورة الصنف…")
                executor.execute {
                    val encoded = ProductImage.encodeUri(this, uri)
                    runOnUiThread {
                        if (encoded == null) {
                            toast("تعذر قراءة هذه الصورة، اختر صورة أخرى.")
                        } else {
                            draftImageData = encoded
                            draftImageUrl = ""
                            persistDraft()
                            toast("أُرفقت صورة الصنف، وستُرفع معه عند الحفظ.")
                            render()
                        }
                    }
                }
            }
            REQUEST_PRODUCT_CAMERA -> {
                @Suppress("DEPRECATION")
                val bitmap = data?.extras?.get("data") as? android.graphics.Bitmap
                if (bitmap == null) {
                    toast("لم تصل صورة من الكاميرا.")
                    return
                }
                executor.execute {
                    val encoded = ProductImage.encodeBitmap(bitmap)
                    runOnUiThread {
                        draftImageData = encoded
                        draftImageUrl = ""
                        persistDraft()
                        toast("أُرفقت صورة الصنف، وستُرفع معه عند الحفظ.")
                        render()
                    }
                }
            }
        }
    }

    private fun captureStoreLocation() {
        toast("جارٍ التقاط موقع المتجر…")
        LocationHelper.currentLocation(this,
            onResult = { lat, lng ->
                runTask(action = {
                    client.saveStoreLocation(lat, lng)
                    "ضُبط موقع المتجر لملاحة موظف التوصيل."
                }, onSuccess = {
                    storeLat = lat; storeLng = lng; render()
                })
            },
            onError = { message -> toast(message) }
        )
    }

    private fun notificationsAllowed(): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    private fun openNotificationSettings() {
        try {
            startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            )
        } catch (e: Exception) {
            startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:$packageName")
                )
            )
        }
    }

    private fun signOut() {
        OrderWatchService.stop(this)
        client.signOut()
        orders = emptyList()
        products = emptyList()
        knownOrderIds.clear()
        firstOrdersLoad = true
        checkAdminState()
    }

    override fun onDestroy() {
        handler.removeCallbacks(poller)
        executor.shutdownNow()
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("authRegistering", authRegistering)
        outState.putString("authEmail", authEmail)
        outState.putString("draftName", draftName)
        outState.putString("draftSize", draftSize)
        outState.putString("draftPrice", draftPrice)
        outState.putString("draftDescription", draftDescription)
        outState.putString("draftImageUrl", if (ProductImage.isDataImage(draftImageUrl)) "" else draftImageUrl)
        outState.putString("draftIcon", draftIcon)
        outState.putBoolean("draftAvailable", draftAvailable)
        outState.putBoolean("showProductForm", showProductForm)
        outState.putString("editingProductId", editingProductId)
        persistDraft()
    }

    private fun formOpen(): Boolean =
        adminState == STATE_SIGNED_OUT || showProductForm || tab == TAB_REPORTS

    /** مسودة محلية ثابتة: خانات الدخول (عدا كلمة المرور) ونموذج
     * المنتج تبقى كما كُتبت حتى بعد إغلاق التطبيق وإعادة فتحه،
     * ولا تُمسح إلا بعد حفظ ناجح. */
    private fun persistDraft() {
        getSharedPreferences(PREFS_DRAFT, MODE_PRIVATE).edit()
            .putBoolean("authRegistering", authRegistering)
            .putString("authEmail", authEmail)
            .putString("draftName", draftName)
            .putString("draftSize", draftSize)
            .putString("draftPrice", draftPrice)
            .putString("draftDescription", draftDescription)
            .putString("draftImageUrl", draftImageUrl)
            .putString("draftImageData", draftImageData)
            .putString("draftIcon", draftIcon)
            .putBoolean("draftAvailable", draftAvailable)
            .putBoolean("showProductForm", showProductForm)
            .putString("editingProductId", editingProductId)
            .apply()
    }

    private fun loadPersistentDraft() {
        val prefs = getSharedPreferences(PREFS_DRAFT, MODE_PRIVATE)
        authRegistering = prefs.getBoolean("authRegistering", false)
        authEmail = prefs.getString("authEmail", "") ?: ""
        draftName = prefs.getString("draftName", "") ?: ""
        draftSize = prefs.getString("draftSize", "") ?: ""
        draftPrice = prefs.getString("draftPrice", "") ?: ""
        draftDescription = prefs.getString("draftDescription", "") ?: ""
        draftImageUrl = prefs.getString("draftImageUrl", "") ?: ""
        draftImageData = prefs.getString("draftImageData", "") ?: ""
        draftIcon = prefs.getString("draftIcon", "💧") ?: "💧"
        draftAvailable = prefs.getBoolean("draftAvailable", true)
        showProductForm = prefs.getBoolean("showProductForm", false)
        editingProductId = prefs.getString("editingProductId", null)
        if (showProductForm) tab = TAB_PRODUCTS
    }

    private fun clearProductDraft() {
        draftName = ""; draftSize = ""; draftPrice = ""
        draftDescription = ""; draftImageUrl = ""; draftImageData = ""
        draftIcon = "💧"; draftAvailable = true
        editingProductId = null
        persistDraft()
    }

    /** يربط خانة إدخال بحالة ثابتة: كل حرف يُحفظ فورًا، وأي
     * إعادة رسم تستعيد النص كما هو بدل خانة فارغة. */
    private fun bindInput(field: EditText, value: String, save: (String) -> Unit): EditText {
        field.setText(value)
        field.setSelection(field.text.length)
        currentInputs.add(field to save)
        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                save(s?.toString() ?: "")
                persistDraft()
            }
        })
        return field
    }

    /** حصاد نص الخانات الحالية قبل هدم شجرة العرض، فلا يضيع حرف. */
    private fun harvestInputs() {
        currentInputs.forEach { (field, save) -> save(field.text?.toString() ?: "") }
        currentInputs.clear()
    }

    private fun startProductDraft(existing: com.waqas.wateradmin.data.WaterProduct?) {
        draftName = existing?.name ?: ""
        draftSize = existing?.size ?: ""
        draftPrice = existing?.price?.toString() ?: ""
        draftDescription = existing?.description ?: ""
        if (existing != null && ProductImage.isDataImage(existing.imageUrl)) {
            draftImageData = existing.imageUrl
            draftImageUrl = ""
        } else {
            draftImageData = ""
            draftImageUrl = existing?.imageUrl ?: ""
        }
        draftIcon = existing?.icon ?: "💧"
        draftAvailable = existing?.available ?: true
        editingProductId = existing?.id
        persistDraft()
    }

    // ---------- الحالة والبيانات ----------

    private fun checkAdminState() {
        if (!client.isSignedIn) {
            adminState = STATE_SIGNED_OUT
            render()
            return
        }
        adminState = STATE_LOADING
        render()
        executor.execute {
            try {
                val adminUid = client.fetchAdminUid()
                runOnUiThread {
                    adminState = when {
                        adminUid.isBlank() -> STATE_UNCLAIMED
                        adminUid == client.uid -> STATE_ADMIN
                        else -> STATE_NOT_ADMIN
                    }
                    render()
                    if (adminState == STATE_ADMIN) {
                        if (OrderWatchService.isEnabled(this@MainActivity)) {
                            OrderWatchService.start(this@MainActivity)
                        }
                        refresh(silent = false)
                    }
                }
            } catch (e: FirebaseException) {
                runOnUiThread {
                    loadError = e.message
                    adminState = STATE_SIGNED_OUT
                    render()
                }
            }
        }
    }

    private fun refresh(silent: Boolean) {
        executor.execute {
            try {
                val fetchedOrders = client.fetchAllOrders()
                val fetchedProducts = client.fetchProducts()
                val fetchedDrivers = try { client.fetchDrivers() }
                    catch (e: Exception) { emptyList() }
                var remitFailed = false
                val fetchedRemittances = try { client.fetchRemittances() }
                    catch (e: Exception) { remitFailed = true; emptyList() }
                val fetchedStore = try { client.fetchStoreLocation() }
                    catch (e: Exception) { null }
                runOnUiThread {
                    val newOrders = fetchedOrders.filter { it.id !in knownOrderIds }
                    if (!firstOrdersLoad && newOrders.isNotEmpty()) {
                        // النغمة القوية والإشعار من خدمة الاستقبال،
                        // وهنا تنبيه مرئي فقط حتى لا تتكرر النغمة.
                        newOrders.forEach {
                            toast(
                                "طلب جديد من ${it.customerName} – " +
                                    WaterLogic.formatPrice(it.total)
                            )
                        }
                    }
                    knownOrderIds.addAll(fetchedOrders.map { it.id })
                    firstOrdersLoad = false
                    orders = fetchedOrders
                    products = fetchedProducts
                    drivers = fetchedDrivers
                    remittances = fetchedRemittances
                    remittancesError = remitFailed
                    if (fetchedStore != null) {
                        storeLat = fetchedStore.first
                        storeLng = fetchedStore.second
                    }
                    loadError = null
                    if (editingProduct == null && editingProductId != null) {
                        editingProduct = fetchedProducts
                            .firstOrNull { it.id == editingProductId }
                    }
                    // تحديث البيانات لا يعيد رسم نموذج مفتوح أبدًا.
                    if (silent) render(background = true) else render()
                }
            } catch (e: FirebaseException) {
                runOnUiThread {
                    if (!silent) {
                        loadError = e.message
                        render(background = true)
                    }
                }
            }
        }
    }

    private fun runTask(action: () -> String, onSuccess: () -> Unit = { refresh(false) }) {
        executor.execute {
            try {
                val message = action()
                runOnUiThread {
                    toast(message)
                    onSuccess()
                }
            } catch (e: FirebaseException) {
                runOnUiThread { toast(e.message ?: "تعذر إتمام العملية.") }
            }
        }
    }

    // ---------- الرسم ----------

    private fun render(background: Boolean = false) {
        // أي إعادة رسم من الخلفية أثناء فتح نموذج إدخال تُلغى تمامًا:
        // لا تُهدم الخانات ولا يضيع التركيز ولا تُغلق لوحة المفاتيح.
        if (background && formOpen() && !showSplash) return
        harvestInputs()
        if (showSplash) {
            val frame = FrameLayout(this)
            frame.addView(
                ImageView(this).apply {
                    setImageResource(R.drawable.design)
                    scaleType = ImageView.ScaleType.CENTER_CROP
                },
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            )
            setContentView(frame)
            return
        }

        val root = column(0)
        root.setBackgroundColor(Palette.BG)
        root.addView(ImageView(this).apply {
            setImageResource(R.drawable.design)
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(150)
            )
        })
        val titleBar = row().apply {
            setBackgroundColor(Palette.DEEP)
            setPadding(dp(16), dp(10), dp(16), dp(10))
        }
        titleBar.addWeighted(
            text(
                "تحكم مياه وقاص", 19f,
                android.graphics.Color.WHITE, bold = true
            )
        )
        if (adminState == STATE_ADMIN) {
            val newCount = orders.count { it.status == WaterOrder.STATUS_NEW }
            titleBar.addView(
                text(
                    "طلبات جديدة: $newCount", 15f,
                    android.graphics.Color.WHITE, bold = true
                )
            )
        }
        root.addView(titleBar)

        val content = column()
        when (adminState) {
            STATE_LOADING -> content.addFull(
                text("جارٍ التحقق من الحساب…", 16f, Palette.MUTED, gravity = Gravity.CENTER)
            )
            STATE_SIGNED_OUT -> renderAuth(content)
            STATE_UNCLAIMED -> renderClaim(content)
            STATE_NOT_ADMIN -> renderNotAdmin(content)
            else -> {
                val tabs = row().apply {
                    setBackgroundColor(android.graphics.Color.WHITE)
                    setPadding(dp(8), dp(6), dp(8), dp(6))
                }
                listOf(
                    TAB_ORDERS to "الطلبات (${orders.size})",
                    TAB_PRODUCTS to "الأصناف (${products.size})",
                    TAB_DRIVERS to "التوصيل (${drivers.count { it.approved }})",
                    TAB_REPORTS to "التقارير",
                    TAB_ACCOUNT to "حسابي"
                ).forEach { (id, label) ->
                    val button = if (tab == id) primaryButton(label) { tab = id; render() }
                    else softButton(label) { tab = id; render() }
                    button.textSize = 13f
                    button.setPadding(dp(2), dp(6), dp(2), dp(6))
                    tabs.addWeighted(button)
                }
                root.addView(tabs)
                when (tab) {
                    TAB_ORDERS -> renderOrders(content)
                    TAB_PRODUCTS -> renderProducts(content)
                    TAB_DRIVERS -> renderDrivers(content)
                    TAB_REPORTS -> renderReports(content)
                    else -> renderAccount(content)
                }
            }
        }
        root.addView(
            scrollOf(content), LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        )
        setContentView(root)
    }

    private fun renderAuth(content: LinearLayout) {
        content.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_launcher)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            layoutParams = LinearLayout.LayoutParams(dp(150), dp(150)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
            }
        })
        content.addFull(space(8))
        if (loadError != null) {
            content.addFull(text(loadError!!, 15f, Palette.RED, gravity = Gravity.CENTER))
        }
        val form = column(0)
        fun drawForm() {
            harvestInputs()
            form.removeAllViews()
            form.addFull(
                text(
                    if (authRegistering) "إنشاء حساب التحكم" else "دخول حساب التحكم",
                    20f, Palette.DEEP, bold = true, gravity = Gravity.CENTER
                )
            )
            val emailInput = bindInput(
                input("البريد الإلكتروني"), authEmail
            ) { authEmail = it }
            val passwordInput = bindInput(
                input("كلمة المرور", password = true), authPassword
            ) { authPassword = it }
            form.addFull(emailInput, 12)
            form.addFull(passwordInput, 8)
            form.addFull(primaryButton(if (authRegistering) "إنشاء الحساب" else "دخول") {
                val email = emailInput.text.toString().trim()
                val password = passwordInput.text.toString()
                if (email.isBlank() || password.isBlank()) {
                    toast("أدخل البريد وكلمة المرور.")
                    return@primaryButton
                }
                runTask(action = {
                    if (authRegistering) {
                        client.signUp(email, password)
                        "أُنشئ حسابك."
                    } else {
                        client.signIn(email, password)
                        "مرحبًا بعودتك."
                    }
                }, onSuccess = { authPassword = ""; checkAdminState() })
            }, 14)
            form.addFull(softButton(
                if (authRegistering) "لدي حساب، تسجيل الدخول" else "أول مرة؟ إنشاء حساب التحكم"
            ) {
                authRegistering = !authRegistering
                persistDraft()
                drawForm()
            }, 10)
        }
        drawForm()
        content.addView(form)
    }

    private fun renderClaim(content: LinearLayout) {
        content.addFull(
            text(
                "تفعيل حساب التحكم", 21f, Palette.DEEP,
                bold = true, gravity = Gravity.CENTER
            )
        )
        content.addFull(
            text(
                "هذا الحساب (${client.email}) سيصبح حساب التحكم الوحيد " +
                    "للمتجر: يستقبل الطلبات ويدير الأصناف والأسعار. " +
                    "فعّله الآن قبل مشاركة تطبيق المتجر مع العملاء، " +
                    "وستُزرع الأصناف الابتدائية تلقائيًا لتعدّل أسعارها بعدها.",
                16f, Palette.INK
            ), 12
        )
        content.addFull(primaryButton("تفعيل هذا الحساب كحساب التحكم") {
            runTask(action = {
                client.claimAdminAndSeed(WaterLogic.seedProducts(System.currentTimeMillis()))
                "فُعّل حساب التحكم وزُرعت الأصناف الابتدائية."
            }, onSuccess = { checkAdminState() })
        }, 16)
        content.addFull(softButton("تسجيل الخروج", Palette.RED) {
            signOut()
        }, 10)
    }

    private fun renderNotAdmin(content: LinearLayout) {
        content.addFull(
            text(
                "هذا الحساب ليس حساب التحكم للمتجر. " +
                    "سجّل الدخول بحساب التحكم الذي فُعّل أول مرة.",
                16f, Palette.RED, gravity = Gravity.CENTER
            )
        )
        content.addFull(softButton("تسجيل الخروج", Palette.RED) {
            signOut()
        }, 14)
    }

    private fun renderOrders(content: LinearLayout) {
        if (!OrderWatchService.isEnabled(this)) {
            content.addFull(
                text(
                    "استقبال الطلبات في الخلفية متوقف؛ لن تصلك نغمة عند " +
                        "طلب جديد والتطبيق مغلق. شغّله من تبويب حسابي.",
                    15f, Palette.RED, gravity = Gravity.CENTER
                )
            )
            content.addFull(space(8))
        } else if (!notificationsAllowed()) {
            content.addFull(
                text(
                    "إذن الإشعارات غير مفعّل؛ فعّله حتى تصلك نغمة الطلب القوية.",
                    15f, Palette.RED, gravity = Gravity.CENTER
                )
            )
            content.addFull(softButton("تفعيل الإشعارات") {
                openNotificationSettings()
            }, 6)
            content.addFull(space(8))
        }
        if (loadError != null) {
            content.addFull(text(loadError!!, 15f, Palette.RED, gravity = Gravity.CENTER))
        }
        val filterStatuses = listOf<String?>(null) + WaterOrder.ALL_STATUSES
        filterStatuses.chunked(5).forEach { chunk ->
            val filters = row()
            chunk.forEach { status ->
                val label = if (status == null) "الكل (${orders.size})"
                else "${WaterLogic.statusLabel(status)} " +
                    "(${orders.count { it.status == status }})"
                val button = if (statusFilter == status) primaryButton(label) {
                    statusFilter = status; render()
                } else softButton(label) { statusFilter = status; render() }
                filters.addWeighted(button)
            }
            content.addView(filters)
            content.addFull(space(6))
        }
        content.addFull(space(12))
        val visible = orders.filter { statusFilter == null || it.status == statusFilter }
        if (visible.isEmpty()) {
            content.addFull(
                text(
                    "لا توجد طلبات هنا بعد. طلبات العملاء من تطبيق المتجر " +
                        "تظهر هنا فور وصولها مع تنبيه.",
                    16f, Palette.MUTED, gravity = Gravity.CENTER
                )
            )
            return
        }
        visible.forEach { order -> content.addView(orderCard(order)) }
    }

    private fun orderCard(order: WaterOrder): View {
        val card = card()
        val top = row()
        top.addWeighted(text(order.customerName, 18f, Palette.INK, bold = true))
        top.addView(
            text(
                WaterLogic.statusLabel(order.status), 16f,
                statusColor(order.status), bold = true
            )
        )
        card.addView(top)
        card.addFull(text("الجوال: ${order.customerPhone}", 15f, Palette.BLUE), 6)
        card.addFull(text("العنوان: ${order.customerAddress}", 15f, Palette.INK), 4)
        if (order.hasCustomerLocation) {
            card.addFull(
                text(
                    "📍 موقع العميل: ${order.customerLat}, ${order.customerLng}",
                    14f, Palette.BLUE
                ), 4
            )
            if (order.deliveryUid.isNotBlank() &&
                order.status != WaterOrder.STATUS_DELIVERED &&
                order.status != WaterOrder.STATUS_CANCELLED
            ) {
                card.addFull(primaryButton("🔴 تتبع المندوب LIVE داخل التطبيق") {
                    startActivity(
                        Intent(this, TrackingActivity::class.java)
                            .putExtra(TrackingActivity.EXTRA_ORDER_ID, order.id)
                    )
                }, 6)
            }
        }
        if (order.deliveryName.isNotBlank()) {
            card.addFull(
                text(
                    "🚚 موظف التوصيل: ${order.deliveryName} – ${order.deliveryPhone}",
                    15f, Palette.INK, bold = true
                ), 6
            )
            if (order.hasDeliveryLocation) {
                val dist = if (order.hasCustomerLocation) {
                    " • المسافة للعميل " + WaterLogic.formatDistance(
                        WaterLogic.distanceKm(
                            order.deliveryLat, order.deliveryLng,
                            order.customerLat, order.customerLng
                        )
                    )
                } else ""
                card.addFull(
                    text(
                        "إحداثيات الموظف: ${order.deliveryLat}, ${order.deliveryLng}" +
                            dist +
                            if (order.deliveryLocationAt > 0L)
                                " • آخر تحديث ${formatDate(order.deliveryLocationAt)}"
                            else "",
                        13f, Palette.BLUE
                    ), 4
                )
            }
        }
        if (order.collectedAmount > 0.0) {
            card.addFull(
                text(
                    "المبلغ المحصّل عند التسليم: " +
                        WaterLogic.formatPrice(order.collectedAmount),
                    15f, Palette.GREEN, bold = true
                ), 4
            )
        }
        if (order.eventsText.isNotBlank()) {
            card.addFull(text(formatEvents(order.eventsText), 13f, Palette.MUTED), 6)
        }
        if (order.notes.isNotBlank()) {
            card.addFull(text("ملاحظات: ${order.notes}", 14f, Palette.MUTED), 4)
        }
        card.addFull(text(order.itemsText, 15f, Palette.INK), 8)
        card.addFull(
            text(
                "الإجمالي: ${WaterLogic.formatPrice(order.total)}" +
                    "  •  ${formatDate(order.createdAt)}",
                16f, Palette.DEEP, bold = true
            ), 6
        )
        // إسناد موظف توصيل معتمد أو فك الإسناد
        val assignRow = row()
        assignRow.addWeighted(primaryButton(
            if (order.deliveryUid.isBlank()) "إسناد لموظف توصيل"
            else "تغيير موظف التوصيل"
        ) { showAssignDialog(order) })
        if (order.deliveryUid.isNotBlank() &&
            order.status != WaterOrder.STATUS_DELIVERED
        ) {
            assignRow.addWeighted(softButton("فك الإسناد", Palette.RED) {
                runTask(action = {
                    client.patchOrder(
                        order.id,
                        mapOf(
                            "deliveryUid" to "", "deliveryName" to "",
                            "deliveryPhone" to "",
                            "status" to WaterOrder.STATUS_READY,
                            "eventsText" to WaterLogic.appendEvent(
                                order.eventsText, "فكّ التحكم إسناد الطلب",
                                System.currentTimeMillis()
                            )
                        )
                    )
                    "فُك إسناد الطلب وصار جاهزًا لموظف آخر."
                })
            })
        }
        card.addFull(assignRow, 10)
        val adminStatuses = listOf(
            WaterOrder.STATUS_NEW, WaterOrder.STATUS_PREPARING,
            WaterOrder.STATUS_READY, WaterOrder.STATUS_CANCELLED
        ).filter { it != order.status }
        val actions = row()
        adminStatuses.forEach { status ->
            val color = if (status == WaterOrder.STATUS_CANCELLED) Palette.RED
            else Palette.BLUE
            actions.addWeighted(softButton(WaterLogic.statusLabel(status), color) {
                runTask(action = {
                    client.patchOrder(
                        order.id,
                        mapOf(
                            "status" to status,
                            "eventsText" to WaterLogic.appendEvent(
                                order.eventsText,
                                "غيّر التحكم الحالة إلى " +
                                    WaterLogic.statusLabel(status),
                                System.currentTimeMillis()
                            )
                        )
                    )
                    "صارت حالة الطلب: ${WaterLogic.statusLabel(status)}"
                })
            })
        }
        card.addFull(actions, 8)
        return card
    }

    private fun showAssignDialog(order: WaterOrder) {
        // الإسناد للمندوب المعتمد المتصل أونلاين الآن فقط؛
        // غير المتصل لا يظهر في القائمة أصلًا.
        val approved = drivers.filter { it.approved && it.isOnlineNow() }
        if (approved.isEmpty()) {
            toast("لا يوجد مندوب متصل الآن؛ الإسناد يظهر فيه المتصلون فقط.")
            tab = TAB_DRIVERS; render(); return
        }
        val labels = approved.map {
            "🟢 ${it.name} – ${it.phone} – متصل الآن"
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("إسناد الطلب لموظف توصيل")
            .setItems(labels) { _, which ->
                val driver = approved[which]
                runTask(action = {
                    client.patchOrder(
                        order.id,
                        mapOf(
                            "deliveryUid" to driver.uid,
                            "deliveryName" to driver.name,
                            "deliveryPhone" to driver.phone,
                            "status" to WaterOrder.STATUS_ASSIGNED,
                            "eventsText" to WaterLogic.appendEvent(
                                order.eventsText,
                                "أسند التحكم الطلب إلى ${driver.name}",
                                System.currentTimeMillis()
                            )
                        )
                    )
                    "أُسند الطلب إلى ${driver.name}."
                })
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun renderDrivers(content: LinearLayout) {
        content.addFull(
            text("موظفو التوصيل", 20f, Palette.DEEP, bold = true)
        )
        content.addFull(
            text(
                "موظف التوصيل يسجّل من تطبيق التوصيل، واعتمادك هنا " +
                    "يفتح له استلام الطلبات الجاهزة وتتبع موقعه أثناء التوصيل.",
                14f, Palette.MUTED
            ), 6
        )
        content.addFull(space(10))
        if (drivers.isEmpty()) {
            content.addFull(
                text(
                    "لا يوجد موظفون مسجلون بعد. شارك تطبيق التوصيل مع " +
                        "موظفك ليسجّل حسابه ثم اعتمده من هنا.",
                    16f, Palette.MUTED, gravity = Gravity.CENTER
                )
            )
            return
        }
        drivers.sortedWith(
            compareByDescending<com.waqas.wateradmin.data.WaterDriver> { it.isOnlineNow() }
                .thenBy { it.name }
        ).forEach { driver ->
            val card = card()
            val top = row()
            val photoView = android.widget.ImageView(this).apply {
                setImageResource(R.drawable.ic_launcher)
                scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                layoutParams = LinearLayout.LayoutParams(dp(64), dp(64))
            }
            if (driver.photo.isNotBlank()) {
                com.waqas.wateradmin.ui.ProductImage.loadInto(driver.photo, photoView)
            }
            top.addView(photoView)
            top.addWeighted(text(driver.name, 18f, Palette.INK, bold = true))
            top.addView(
                text(
                    if (driver.approved) "معتمد" else "بانتظار الاعتماد",
                    15f, if (driver.approved) Palette.GREEN else Palette.ORANGE,
                    bold = true
                )
            )
            card.addView(top)
            val onlineNow = driver.isOnlineNow()
            card.addFull(
                text(
                    if (onlineNow) "🟢 متصل الآن – يظهر في الإسناد"
                    else "⚪ غير متصل – لا يظهر في الإسناد" +
                        if (driver.lastSeenAt > 0L)
                            " • آخر ظهور ${formatDate(driver.lastSeenAt)}" else "",
                    15f, if (onlineNow) Palette.GREEN else Palette.MUTED,
                    bold = true
                ), 6
            )
            card.addFull(text("الجوال: ${driver.phone}", 15f, Palette.BLUE), 4)
            card.addFull(text("البريد: ${driver.email}", 14f, Palette.MUTED), 2)
            card.addFull(
                text(
                    "رقم الهوية: " +
                        driver.nationalId.ifBlank { "لم يُدخله المندوب بعد" },
                    14f, Palette.INK
                ), 2
            )
            val active = orders.count {
                it.deliveryUid == driver.uid &&
                    it.status != WaterOrder.STATUS_DELIVERED &&
                    it.status != WaterOrder.STATUS_CANCELLED
            }
            card.addFull(
                text(
                    "طلبات نشطة معه: $active" +
                        if (driver.locationAt > 0L)
                            " • آخر موقع ${formatDate(driver.locationAt)}"
                        else "",
                    14f, Palette.INK
                ), 4
            )
            val actions = row()
            if (driver.approved) {
                actions.addWeighted(softButton("إيقاف الاعتماد", Palette.RED) {
                    runTask(action = {
                        client.setDriverApproved(driver.uid, false)
                        "أُوقف اعتماد ${driver.name}."
                    })
                })
            } else {
                actions.addWeighted(primaryButton("اعتماد موظف التوصيل") {
                    runTask(action = {
                        client.setDriverApproved(driver.uid, true)
                        "اعتُمد ${driver.name} موظف توصيل."
                    })
                })
            }
            val activeOrder = orders.firstOrNull {
                it.deliveryUid == driver.uid &&
                    it.status != WaterOrder.STATUS_DELIVERED &&
                    it.status != WaterOrder.STATUS_CANCELLED
            }
            if (activeOrder != null) {
                actions.addWeighted(softButton("🔴 تتبعه LIVE داخل التطبيق") {
                    startActivity(
                        Intent(this, TrackingActivity::class.java)
                            .putExtra(TrackingActivity.EXTRA_ORDER_ID, activeOrder.id)
                    )
                })
            }
            card.addFull(actions, 10)
            content.addView(card)
        }
    }

    private fun formatEvents(eventsText: String): String =
        eventsText.lines().filter { it.isNotBlank() }.joinToString("\n") { line ->
            val time = line.substringBefore("|").toLongOrNull() ?: 0L
            val label = line.substringAfter("|", line)
            "• $label" + if (time > 0L) " – ${formatDate(time)}" else ""
        }

    private fun renderProducts(content: LinearLayout) {
        content.addFull(primaryButton("＋ إضافة منتج جديد") {
            if (showProductForm) {
                toast("أكمل النموذج الحالي أو ألغِه أولًا حتى لا تضيع كتابتك.")
                return@primaryButton
            }
            editingProduct = null
            startProductDraft(null)
            showProductForm = true
            persistDraft()
            render()
        })
        content.addFull(space(12))
        if (showProductForm) {
            content.addView(productForm(editingProduct))
            content.addFull(space(12))
        }
        if (products.isEmpty() && !showProductForm) {
            content.addFull(
                text(
                    "لا توجد أصناف بعد. أضف أول منتج وسيظهر في المتجر فورًا.",
                    16f, Palette.MUTED, gravity = Gravity.CENTER
                )
            )
        }
        products.forEach { product -> content.addView(productCard(product)) }
    }

    private fun productCard(product: WaterProduct): View {
        val card = card()
        val top = row()
        val iconView = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(56), dp(56))
            scaleType = ImageView.ScaleType.CENTER_CROP
            setImageResource(R.drawable.ic_launcher)
        }
        ProductImage.loadInto(product.imageUrl, iconView)
        top.addView(iconView)
        val titles = column(0).apply { setPadding(dp(12), 0, dp(12), 0) }
        titles.addFull(text("${product.icon} ${product.name}", 17f, Palette.INK, bold = true))
        titles.addFull(text(product.size, 14f, Palette.BLUE, bold = true))
        top.addWeighted(titles)
        top.addView(
            text(
                if (product.available) "متوفر" else "مخفي",
                14f, if (product.available) Palette.GREEN else Palette.RED, bold = true
            )
        )
        card.addView(top)
        if (product.description.isNotBlank()) {
            card.addFull(text(product.description, 14f, Palette.MUTED), 6)
        }
        card.addFull(
            text(WaterLogic.formatPrice(product.price), 18f, Palette.DEEP, bold = true), 6
        )
        val actions = row()
        actions.addWeighted(softButton("تعديل") {
            if (showProductForm) {
                toast("أكمل النموذج الحالي أو ألغِه أولًا حتى لا تضيع كتابتك.")
                return@softButton
            }
            editingProduct = product
            startProductDraft(product)
            showProductForm = true
            persistDraft()
            render()
        })
        actions.addWeighted(softButton(
            if (product.available) "إخفاء" else "إظهار"
        ) {
            runTask(action = {
                client.updateProduct(
                    product.copy(
                        available = !product.available,
                        updatedAt = System.currentTimeMillis()
                    )
                )
                if (product.available) "أُخفي المنتج من المتجر." else "ظهر المنتج في المتجر."
            })
        })
        actions.addWeighted(softButton("حذف", Palette.RED) {
            AlertDialog.Builder(this)
                .setTitle("حذف المنتج")
                .setMessage(
                    "سيُحذف «${product.name} – ${product.size}» نهائيًا " +
                        "من المتجر. هل أنت متأكد؟"
                )
                .setPositiveButton("نعم، احذف") { _, _ ->
                    runTask(action = {
                        client.deleteProduct(product.id)
                        "حُذف المنتج من المتجر."
                    })
                }
                .setNegativeButton("تراجع", null)
                .show()
        })
        card.addFull(actions, 10)
        return card
    }

    private fun productForm(existing: WaterProduct?): View {
        val card = card()
        card.addFull(
            text(
                if (existing == null) "منتج جديد" else "تعديل المنتج",
                18f, Palette.DEEP, bold = true
            )
        )
        val nameInput = bindInput(input("اسم المنتج"), draftName) { draftName = it }
        val sizeInput = bindInput(
            input("الحجم / العبوة (مثال: كرتون 600 مل × 30)"), draftSize
        ) { draftSize = it }
        val priceInput = bindInput(
            input("السعر بالريال", numeric = true), draftPrice
        ) { draftPrice = it }
        val descInput = bindInput(
            input("الوصف", multiline = true), draftDescription
        ) { draftDescription = it }
        val imageInput = bindInput(
            input("رابط صورة المنتج (اختياري)"), draftImageUrl
        ) { draftImageUrl = it }
        val preview = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(190)
            )
            scaleType = ImageView.ScaleType.CENTER_CROP
            setImageResource(R.drawable.design)
        }
        val previewValue = draftImageData.ifBlank { draftImageUrl }
        if (previewValue.isNotBlank()) ProductImage.loadInto(previewValue, preview)
        val iconInput = bindInput(
            input("أيقونة (رمز واحد)"), draftIcon
        ) { draftIcon = it }
        val availableSwitch = Switch(this).apply {
            text = "متوفر في المتجر"
            textSize = 16f
            isChecked = draftAvailable
            setOnCheckedChangeListener { _, checked ->
                draftAvailable = checked
                persistDraft()
            }
        }
        card.addFull(nameInput, 10)
        card.addFull(sizeInput, 8)
        card.addFull(priceInput, 8)
        card.addFull(descInput, 8)
        card.addFull(
            text("صورة الصنف", 16f, Palette.INK, bold = true), 10
        )
        card.addFull(preview, 8)
        val imageActions = row()
        imageActions.addWeighted(primaryButton("🖼️ رفع صورة من المعرض") {
            harvestInputs()
            try {
                @Suppress("DEPRECATION")
                startActivityForResult(
                    Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "image/*"
                    },
                    REQUEST_PRODUCT_GALLERY
                )
            } catch (e: Exception) {
                toast("المعرض غير متاح في هذا الهاتف.")
            }
        })
        imageActions.addWeighted(softButton("📷 تصوير") {
            harvestInputs()
            try {
                @Suppress("DEPRECATION")
                startActivityForResult(
                    Intent(MediaStore.ACTION_IMAGE_CAPTURE),
                    REQUEST_PRODUCT_CAMERA
                )
            } catch (e: Exception) {
                toast("الكاميرا غير متاحة في هذا الهاتف.")
            }
        })
        if (previewValue.isNotBlank()) {
            imageActions.addWeighted(softButton("إزالة الصورة", Palette.RED) {
                draftImageData = ""
                draftImageUrl = ""
                persistDraft()
                render()
            })
        }
        card.addFull(imageActions, 8)
        card.addFull(
            text(
                if (draftImageData.isNotBlank())
                    "الصورة مرفقة ومحفوظة في المسودة، وستظهر في المتجر عند حفظ الصنف."
                else "ارفع صورة الصنف من المعرض أو صوّرها، أو اترك رابط صورة اختياريًا.",
                14f, Palette.MUTED
            ), 6
        )
        card.addFull(imageInput, 8)
        card.addFull(iconInput, 8)
        card.addFull(availableSwitch, 8)
        val actions = row()
        actions.addWeighted(primaryButton("حفظ") {
            val name = nameInput.text.toString().trim()
            val size = sizeInput.text.toString().trim()
            val price = priceInput.text.toString().trim().toDoubleOrNull()
            if (name.isBlank() || size.isBlank() || price == null || price < 0) {
                toast("أكمل الاسم والحجم وسعرًا صحيحًا.")
                return@primaryButton
            }
            val now = System.currentTimeMillis()
            val product = WaterProduct(
                id = existing?.id ?: editingProductId ?: "",
                name = name, size = size,
                description = descInput.text.toString().trim(),
                price = price,
                available = availableSwitch.isChecked,
                imageUrl = draftImageData.ifBlank { imageInput.text.toString().trim() },
                icon = iconInput.text.toString().trim().ifBlank { "💧" },
                sortOrder = existing?.sortOrder ?: (products.size + 1),
                createdAt = existing?.createdAt ?: now,
                updatedAt = now
            )
            runTask(action = {
                if (product.id.isBlank()) {
                    client.createProduct(product)
                    "أُضيف المنتج وظهر في المتجر."
                } else {
                    client.updateProduct(product)
                    "حُدّث المنتج في المتجر."
                }
            }, onSuccess = {
                showProductForm = false
                editingProduct = null
                clearProductDraft()
                refresh(false)
            })
        })
        actions.addWeighted(softButton("إلغاء", Palette.RED) {
            showProductForm = false
            editingProduct = null
            persistDraft()
            render()
        })
        card.addFull(actions, 12)
        return card
    }


    // ---------- التقارير والحسابات وكشف العجز ----------

    private fun shareReport(subject: String, body: String, type: String) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            this.type = type
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, body)
        }
        try {
            startActivity(Intent.createChooser(intent, "مشاركة التقرير"))
        } catch (e: Exception) {
            toast("لا يوجد تطبيق مشاركة متاح.")
        }
    }

    private fun renderReports(content: LinearLayout) {
        val report = ReportLogic.compute(
            orders, remittances, reportMonthly, reportAnchor)
        val periodLabel = ReportLogic.label(reportMonthly, reportAnchor)
        content.addFull(text("التقارير والحسابات", 20f, Palette.DEEP, bold = true))
        val toggle = row()
        toggle.addWeighted(
            if (!reportMonthly) primaryButton("يومي") {
                reportMonthly = false; render()
            } else softButton("يومي") { reportMonthly = false; render() })
        toggle.addWeighted(
            if (reportMonthly) primaryButton("شهري") {
                reportMonthly = true; render()
            } else softButton("شهري") { reportMonthly = true; render() })
        content.addFull(toggle, 10)
        val nav = row()
        nav.addWeighted(softButton("◀ السابق") {
            reportAnchor = ReportLogic.shift(reportMonthly, reportAnchor, -1)
            render()
        })
        nav.addWeighted(text(periodLabel, 16f, Palette.INK, bold = true,
            gravity = Gravity.CENTER))
        nav.addWeighted(softButton("التالي ▶") {
            reportAnchor = ReportLogic.shift(reportMonthly, reportAnchor, 1)
            render()
        })
        content.addFull(nav, 8)
        content.addFull(softButton("اليوم / الشهر الحالي") {
            reportAnchor = System.currentTimeMillis(); render()
        }, 6)
        if (remittancesError) {
            val warn = card()
            warn.addFull(text(
                "⚠️ سجل التوريدات غير متاح بعد: يحتاج نشر قواعد " +
                    "Firestore الجديدة من المتصفح. تقارير الطلبات " +
                    "والتحصيل والعجز أدناه تعمل من الطلبات نفسها، " +
                    "وتسجيل التوريد يعمل فور نشر القواعد.",
                14f, Palette.RED))
            content.addView(warn)
        }
        val summary = card()
        summary.addFull(text("ملخص $periodLabel", 17f, Palette.DEEP, bold = true))
        summary.addFull(text(
            "الطلبات: ${report.orders.size} • المسلّمة: " +
                "${report.deliveredOrders.size} • الملغية: " +
                "${report.cancelledCount}", 15f, Palette.INK), 6)
        summary.addFull(text(
            "إجمالي المبيعات: ${WaterLogic.formatPrice(report.sales)}" +
                " • مبيعات المسلّمة: " +
                WaterLogic.formatPrice(report.deliveredSales),
            15f, Palette.INK), 4)
        summary.addFull(text(
            "المحصّل عند التسليم: " +
                WaterLogic.formatPrice(report.collected) +
                " • المورّد: " + WaterLogic.formatPrice(report.remitted) +
                " • غير المورّد: " +
                WaterLogic.formatPrice(report.unremitted),
            15f, Palette.INK), 4)
        summary.addFull(text(
            "المعلّق غير المسلّم: ${report.pendingCount} طلبًا – " +
                WaterLogic.formatPrice(report.pendingAmount),
            15f, Palette.ORANGE, bold = true), 4)
        summary.addFull(text(
            "إجمالي العجز: " + WaterLogic.formatPrice(report.totalDeficit) +
                " (عجز تحصيل " +
                WaterLogic.formatPrice(report.shortageAmount) +
                " + محصّل لم يُورّد)",
            16f, if (report.totalDeficit > 0.001) Palette.RED
            else Palette.GREEN, bold = true), 4)
        val shareRow = row()
        shareRow.addWeighted(primaryButton("مشاركة نصًا") {
            shareReport("تقرير مياه وقاص – $periodLabel",
                ReportLogic.textReport(report, periodLabel), "text/plain")
        })
        shareRow.addWeighted(softButton("مشاركة CSV") {
            shareReport("تقرير مياه وقاص – $periodLabel",
                ReportLogic.csvReport(report, periodLabel), "text/csv")
        })
        summary.addFull(shareRow, 10)
        content.addView(summary)

        if (report.topItems.isNotEmpty()) {
            val itemsCard = card()
            itemsCard.addFull(text("أفضل الأصناف مبيعًا", 17f,
                Palette.DEEP, bold = true))
            report.topItems.forEach { item ->
                itemsCard.addFull(text(
                    "• ${item.name} × ${item.quantity} = " +
                        WaterLogic.formatPrice(item.value),
                    15f, Palette.INK), 4)
            }
            content.addView(itemsCard)
        }

        val driversCard = card()
        driversCard.addFull(text("حسابات المناديب في الفترة", 17f,
            Palette.DEEP, bold = true))
        if (report.driverAccounts.isEmpty()) {
            driversCard.addFull(text(
                "لا تحصيل ولا توريد في هذه الفترة.", 15f, Palette.MUTED), 6)
        }
        report.driverAccounts.forEach { account ->
            val cumulative = ReportLogic.driverBalance(
                orders, remittances, account.uid)
            driversCard.addFull(text(
                "🚚 ${account.name}: سلّم ${account.delivered} • حصّل " +
                    WaterLogic.formatPrice(account.collected) + " • ورّد " +
                    WaterLogic.formatPrice(account.remitted),
                15f, Palette.INK, bold = true), 8)
            driversCard.addFull(text(
                "رصيد الفترة/العجز: " +
                    WaterLogic.formatPrice(account.balance) +
                    " • الرصيد التراكمي الكلي: " +
                    WaterLogic.formatPrice(cumulative),
                15f, if (account.balance > 0.001 || cumulative > 0.001)
                    Palette.RED else Palette.GREEN, bold = true), 2)
            driversCard.addFull(softButton("تسجيل توريد من ${account.name}") {
                remitDriverUid = account.uid; render()
            }, 4)
        }
        content.addView(driversCard)

        val shortageCard = card()
        shortageCard.addFull(text("كشف العجز", 17f, Palette.DEEP, bold = true))
        if (report.shortageOrders.isEmpty() &&
            report.driverAccounts.none { it.balance > 0.001 }) {
            shortageCard.addFull(text("لا عجز في هذه الفترة. ✅",
                15f, Palette.GREEN, bold = true), 6)
        }
        report.shortageOrders.forEach { order ->
            shortageCard.addFull(softButton(
                "طلب ${order.customerName}: إجمالي " +
                    WaterLogic.formatPrice(order.total) + "، حُصّل " +
                    WaterLogic.formatPrice(order.collectedAmount) +
                    "، العجز " + WaterLogic.formatPrice(
                        order.total - order.collectedAmount),
                Palette.RED) {
                statusFilter = WaterOrder.STATUS_DELIVERED
                tab = TAB_ORDERS; render()
            }, 6)
        }
        report.driverAccounts.filter { it.balance > 0.001 }.forEach {
            shortageCard.addFull(softButton(
                "مندوب ${it.name}: محصّل لم يُورّد " +
                    WaterLogic.formatPrice(it.balance), Palette.RED) {
                remitDriverUid = it.uid; render()
            }, 6)
        }
        content.addView(shortageCard)

        // تسجيل توريد
        val remitCard = card()
        remitCard.addFull(text("تسجيل توريد من مندوب", 17f,
            Palette.DEEP, bold = true))
        val approvedDrivers = drivers.filter { it.approved }
        if (approvedDrivers.isEmpty()) {
            remitCard.addFull(text("لا مناديب معتمدون بعد.",
                15f, Palette.MUTED), 6)
        } else {
            if (remitDriverUid.isBlank() ||
                approvedDrivers.none { it.uid == remitDriverUid }) {
                remitDriverUid = approvedDrivers.first().uid
            }
            approvedDrivers.forEach { driver ->
                val balance = ReportLogic.driverBalance(
                    orders, remittances, driver.uid)
                val label = "${driver.name} – رصيده " +
                    WaterLogic.formatPrice(balance)
                remitCard.addFull(
                    if (remitDriverUid == driver.uid)
                        primaryButton(label) { }
                    else softButton(label) {
                        remitDriverUid = driver.uid; render()
                    }, 6)
            }
            val amountInput = bindInput(
                input("مبلغ التوريد بالريال", numeric = true), remitAmount
            ) { remitAmount = it }
            val noteInput = bindInput(
                input("ملاحظة (اختيارية)"), remitNote
            ) { remitNote = it }
            remitCard.addFull(amountInput, 10)
            remitCard.addFull(noteInput, 8)
            remitCard.addFull(primaryButton("تسجيل التوريد") {
                val amount = amountInput.text.toString().trim()
                    .toDoubleOrNull()
                val driver = approvedDrivers
                    .firstOrNull { it.uid == remitDriverUid }
                if (driver == null || amount == null || amount <= 0) {
                    toast("اختر المندوب وأدخل مبلغ توريد صحيحًا.")
                    return@primaryButton
                }
                val note = noteInput.text.toString().trim()
                runTask(action = {
                    try {
                        client.createRemittance(
                            driver.uid, driver.name, amount, note)
                    } catch (e: FirebaseException) {
                        throw FirebaseException(
                            "تعذر تسجيل التوريد؛ يلزم نشر قواعد " +
                                "Firestore الجديدة من المتصفح أولًا. " +
                                (e.message ?: ""))
                    }
                    "سُجّل توريد ${WaterLogic.formatPrice(amount)} " +
                        "من ${driver.name} ونقص عجزه فورًا."
                }, onSuccess = {
                    remitAmount = ""; remitNote = ""
                    refresh(false)
                })
            }, 12)
        }
        content.addView(remitCard)

        val logCard = card()
        logCard.addFull(text("سجل التوريدات", 17f, Palette.DEEP, bold = true))
        if (remittances.isEmpty()) {
            logCard.addFull(text("لا توريدات مسجلة بعد.",
                15f, Palette.MUTED), 6)
        }
        remittances.take(30).forEach { r ->
            logCard.addFull(text(
                "• ${formatDate(r.createdAt)} – ${r.driverName}: " +
                    WaterLogic.formatPrice(r.amount) +
                    if (r.note.isNotBlank()) " (${r.note})" else "",
                14f, Palette.INK), 4)
        }
        content.addView(logCard)
    }

    private fun renderAccount(content: LinearLayout) {
        content.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_launcher)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            layoutParams = LinearLayout.LayoutParams(dp(150), dp(150)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
            }
        })
        content.addFull(space(8))
        content.addFull(
            text("حساب التحكم", 20f, Palette.DEEP, bold = true, gravity = Gravity.CENTER)
        )
        content.addFull(text(client.email, 16f, Palette.MUTED, gravity = Gravity.CENTER))
        content.addFull(
            text(
                "الأصناف: ${products.size}  •  الطلبات: ${orders.size}  •  " +
                    "جديدة: ${orders.count { it.status == WaterOrder.STATUS_NEW }}",
                15f, Palette.INK, gravity = Gravity.CENTER
            ), 10
        )
        val watchSwitch = Switch(this).apply {
            text = "استقبال الطلبات ونغمة قوية عند طلب جديد"
            textSize = 16f
            isChecked = OrderWatchService.isEnabled(this@MainActivity)
            setOnCheckedChangeListener { _, checked ->
                OrderWatchService.setEnabled(this@MainActivity, checked)
                toast(
                    if (checked) "يعمل استقبال الطلبات في الخلفية."
                    else "توقف استقبال الطلبات في الخلفية."
                )
                render()
            }
        }
        content.addFull(watchSwitch, 16)
        content.addFull(
            text(
                "عند طلب عميل من تطبيق المتجر تصلك نغمة قوية واهتزاز " +
                    "وإشعار يفتح الطلبات، حتى والتطبيق في الخلفية، ما دام " +
                    "استقبال الطلبات مشغّلًا.",
                14f, Palette.MUTED, gravity = Gravity.CENTER
            ), 6
        )
        if (!notificationsAllowed()) {
            content.addFull(
                text(
                    "إذن الإشعارات متوقف. فعّله من إعدادات الهاتف: " +
                        "التطبيقات ← وقاص – تحكم المياه ← الإشعارات ← السماح.",
                    15f, Palette.RED, gravity = Gravity.CENTER
                ), 10
            )
            content.addFull(softButton("فتح إعدادات الإشعارات") {
                openNotificationSettings()
            }, 8)
        }
        content.addFull(space(14))
        content.addFull(
            text("موقع المتجر / المخزن", 17f, Palette.INK, bold = true)
        )
        content.addFull(
            text(
                if (storeLat != 0.0 || storeLng != 0.0)
                    "📍 $storeLat, $storeLng – يتنقل إليه موظف التوصيل لاستلام الطلبات."
                else "لم يُضبط بعد؛ اضبطه من موقعك الحالي لملاحة موظف التوصيل.",
                14f, Palette.MUTED
            ), 6
        )
        content.addFull(softButton("ضبط موقع المتجر من موقعي الحالي") {
            if (LocationHelper.hasPermission(this)) captureStoreLocation()
            else LocationHelper.requestPermission(this, 22)
        }, 8)
        content.addFull(primaryButton("تحديث الآن") { refresh(false) }, 16)
        content.addFull(softButton("تسجيل الخروج", Palette.RED) {
            signOut()
        }, 10)
    }

    // ---------- مساعدات ----------

    private fun statusColor(status: String): Int = when (status) {
        WaterOrder.STATUS_NEW -> Palette.ORANGE
        WaterOrder.STATUS_PREPARING -> Palette.BLUE
        WaterOrder.STATUS_READY -> Palette.ORANGE
        WaterOrder.STATUS_ASSIGNED -> Palette.BLUE
        WaterOrder.STATUS_PICKED_UP -> Palette.SKY
        WaterOrder.STATUS_ON_THE_WAY -> Palette.SKY
        WaterOrder.STATUS_ARRIVED -> Palette.GREEN
        WaterOrder.STATUS_DELIVERED -> Palette.GREEN
        else -> Palette.RED
    }

    private fun formatDate(millis: Long): String =
        if (millis <= 0L) "" else SimpleDateFormat("d/M/yyyy – h:mm a", Locale("ar"))
            .format(Date(millis))

    private fun loadRemoteImage(url: String, target: ImageView) {
        executor.execute {
            try {
                val bitmap = URL(url).openStream().use { BitmapFactory.decodeStream(it) }
                if (bitmap != null) runOnUiThread { target.setImageBitmap(bitmap) }
            } catch (e: Exception) {
                // تبقى أيقونة الشعار بديلًا
            }
        }
    }

    companion object {
        private const val TAB_ORDERS = 0
        private const val TAB_PRODUCTS = 1
        private const val TAB_ACCOUNT = 2
        private const val TAB_DRIVERS = 3
        private const val TAB_REPORTS = 4
        private const val STATE_LOADING = 0
        private const val STATE_SIGNED_OUT = 1
        private const val STATE_UNCLAIMED = 2
        private const val STATE_NOT_ADMIN = 3
        private const val STATE_ADMIN = 4
        private const val PREFS_DRAFT = "form_draft"
        private const val REQUEST_PRODUCT_GALLERY = 41
        private const val REQUEST_PRODUCT_CAMERA = 42
    }
}
