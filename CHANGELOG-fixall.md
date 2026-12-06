# Universe-Alaa 1.0.2 — fix-all-screens (universe/fix-all-screens)

## عربي — ما تم إصلاحه
1. **Live فارغ + عدّاد 0/0/0**: `entries()` كانت ترجع قائمة فارغة أولاً ثم تنتظر نتيجة worker قد تُسقَط بصمت إذا تغيّر المفتاح أو لم تكن الفهرسة جاهزة — انحشار دائم على "جارٍ تحميل المكتبة…". صارت القائمة تُحسَب فوراً بعد بناء الفهرسة وتُخزَّن، والعدّاد لا يُرسم إلا عند وجود محتوى (1–10 / المجموع).
2. **الأفلام/المسلسلات عالق على "جارٍ تحميل المكتبة…"**: عند بدء الدخول إلى نوع بلا محتوى في اللقطة المحفوظة، التطبيق يحمّل أول فئة حقيقية تلقائياً (Xtream on-demand) بدل ترك "الكل" فارغاً للأبد؛ رسالة الفشل صارت صادقة: "المكتبة غير متاحة. حاول مرة أخرى." مع إعادة رسم تلقائية بعد فشل الفهرسة.
3. **Toast الإنجليزية "Loading live channels…"**: شريط التقدم (الشريط السفلي) صار يُمرَّر عبر `statusCopy()` الذي يترجم كل سلاسل التقدم الإنجليزية إلى "جارٍ تحميل القنوات…".
4. **أسماء الفئات المقطوعة بـ "…"**: صفوف فئات Atlas صارت تصغّر الخط تلقائياً للأسماء الطويلة (29→25→22→19) فتظهر أكبر قدر من الاسم، والاسم الكامل في `contentDescription`.
5. **تداخل العنوان**: عنوان Atlas صار 56f والعرض 920 (ينتهي عند 1050 قبل UNIVERSE بـ 1373) والعنوان الفرعي بعرض 800؛ عنوان شريط VOD مقيّد بعرض 560.
6. **البوستر والبادجات**: بطاقات Atlas VOD تستخدم `displayTitle()` (تحذف بادئة الجودة من العنوان) و`badgeFor()` (بادج من اسم المحتوى الحقيقي، يختفي إن غاب) بدلاً من أسماء خام؛ البوستر الزخرفي يبقى خلف العمل الفعلي الذي يغطيه.

## English — root causes fixed
1. Live empty + "0/0/0" counter: async `entries()` round-trip dropped its result silently → permanent loading. Now synchronous post-index computation + cached; counter only rendered when non-empty.
2. Movies/Series stuck on "جارٍ تحميل المكتبة…": empty kinds (Xtream on-demand: only one live category preloaded; VOD none) never auto-loaded for "الكل". Now first real category auto-loads once per kind/category; index failure shows honest "المكتبة غير متاحة. حاول مرة أخرى." and redraws.
3. English "Loading live channels…" pill: progress funnel localised via `statusCopy()` (Loading/Reading/Saving/Connecting/Fetching/Downloading → جارٍ تحميل القنوات…).
4. Truncated category names: auto-shrinking font by title length; full name kept in contentDescription.
5. Title overlap: tightened geometry (title ends 1050 before UNIVERSE at 1373; VOD title width capped 560).
6. Posters/badges: Atlas VOD cards use `VodBrowseStyles.displayTitle()` + `badgeFor()` (hidden when null).

## Verification
- Full Robolectric suite + new AtlasFixScreenshotsTest (1920x1080): see test summary in delivery message.
- Screenshots: build/fixall-captures (live/movies/series/home) + app/screenshots (VOD styles) + build/atlas-captures (all themes).
- NOT tested: real TV, physical remote (D-pad hardware), real provider network load, overscan 5%, bidi edge cases, API 23–24, shadows, meminfo. Evidence is Robolectric/screenshot only unless done on device.
