package com.kartonascan.app

import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class ProductAttributes(
    val brand: String,
    val category: String,
    val sizeLabel: String,
    val flavor: String
)

data class ParsedDateTime(
    val dateIso: String,
    val timeHm: String
)

data class CatalogProduct(
    val name: String,
    val piecesPerUnit: Int = 0,
    val avgPrice: Double = 0.0,
    val costPrice: Double = 0.0,
    val brand: String = "",
    val category: String = "",
    val sizeLabel: String = "",
    val flavor: String = "",
    val stockQty: Double = 0.0,
    val minStock: Double = 5.0
)

data class ProductMatchResult(
    val productName: String,
    val matchedCatalog: Boolean,
    val confidence: Double,
    val suggestions: List<String>,
    val catalogAvgPrice: Double = 0.0,
    val catalogPieces: Int = 0
)

class ProductDictionary(val db: DatabaseHelper) {

    companion object {
        val DEFAULT_CATALOG = listOf(
            CatalogProduct("اكوا دلتا مياه طبيعية - 600 مل", 20, 91.0),
            CatalogProduct("اونا عصير تفاح - 200 مل", 27, 95.0),
            CatalogProduct("اونا عصير جوافة - 200 مل", 27, 95.0),
            CatalogProduct("اونا عصير كوكتيل - 200 مل", 27, 95.0),
            CatalogProduct("اونا عصير مانجو - 200 مل", 27, 95.0),
            CatalogProduct("بيج فريش مشروب غازي بطعم الليمونادة - 360 مل", 12, 99.0),
            CatalogProduct("بيج مشروب غازي بطعم البرتقال - 360 مل", 12, 98.0),
            CatalogProduct("بيج مشروب غازي بطعم التفاح الاخضر - 360 مل", 12, 99.0),
            CatalogProduct("بيج مشروب غازي بطعم الكولا - 360 مل", 12, 99.0),
            CatalogProduct("بيورتي مياه طبيعية - 1.5 لتر", 12, 88.0),
            CatalogProduct("بيورتي مياه طبيعية - 550 مل", 20, 86.0),
            CatalogProduct("توب مشروب شعير بطعم الاناناس - 1 لتر", 6, 67.0),
            CatalogProduct("توب مشروب شعير بطعم الاناناس - 2 لتر", 6, 109.0),
            CatalogProduct("توب مشروب شعير بطعم الاناناس - 350 مل", 12, 56.0),
            CatalogProduct("توب مشروب غازي بطعم البرتقال - 1 لتر", 6, 66.0),
            CatalogProduct("توب مشروب غازي بطعم البرتقال - 2 لتر", 6, 112.0),
            CatalogProduct("توب مشروب غازي بطعم البرتقال - 350 مل", 12, 56.0),
            CatalogProduct("توب مشروب غازي بطعم التفاح - 2 لتر", 6, 112.0),
            CatalogProduct("توب مشروب غازي بطعم التفاح الاحمر - 2 لتر", 6, 110.0),
            CatalogProduct("توب مشروب غازي بطعم التفاح الاخضر - 1 لتر", 6, 65.0),
            CatalogProduct("توب مشروب غازي بطعم التفاح الاخضر - 350 مل", 12, 56.0),
            CatalogProduct("توب مشروب غازي بطعم الكولا - 1 لتر", 6, 66.0),
            CatalogProduct("توب مشروب غازي بطعم الكولا - 2 لتر", 6, 110.0),
            CatalogProduct("توب مشروب غازي بطعم الكولا - 350 مل", 12, 55.5),
            CatalogProduct("توب مشروب غازي بطعم الليمون - 1 لتر", 6, 66.0),
            CatalogProduct("توب مشروب غازي بطعم الليمون - 2 لتر", 6, 110.0),
            CatalogProduct("توب مشروب غازي بطعم الليمون - 350 مل", 12, 55.5),
            CatalogProduct("توب مشروب غازي بطعم الليمون النعناع - 1 لتر", 6, 66.0),
            CatalogProduct("توب مشروب غازي بطعم الليمون النعناع - 350 مل", 12, 56.0),
            CatalogProduct("تويست مشروب طاقة - 250 مل", 24, 318.5),
            CatalogProduct("تويست مشروب طاقة بطعم التوت وجوز الهند - 250 مل", 24, 341.5),
            CatalogProduct("سينا كولا مشروب غازي اكسترا شعير اناناس - 400 مل", 12, 55.0),
            CatalogProduct("فولت مشروب طاقة - 200 مل", 12, 108.0),
            CatalogProduct("فولت مشروب طاقة - 300 مل", 12, 154.5),
            CatalogProduct("ماكسي اورجينال مشروب غازي بطعم الاناناس - 2 لتر", 6, 170.0),
            CatalogProduct("ماكسي اورجينال مشروب غازي بطعم البرتقال - 2 لتر", 6, 172.0),
            CatalogProduct("ماكسي اورجينال مشروب غازي بطعم الليمون - 2 لتر", 6, 171.5),
            CatalogProduct("ماكسي اورجينال مشروب غازي بطعم ليمون نعناع - 2 لتر", 6, 172.0),
            CatalogProduct("ماكسي اورجينال مشروب غازي بطعم ليمون نعناع - 400 مل", 12, 117.25),
            CatalogProduct("ماكسي مشروب شعير بطعم الاناناس - 1 لتر", 6, 118.5),
            CatalogProduct("ماكسي مشروب غازي بطعم الاناناس - 400 مل", 12, 117.5),
            CatalogProduct("ماكسي مشروب غازي بطعم البرتقال - 1 لتر", 6, 117.5),
            CatalogProduct("ماكسي مشروب غازي بطعم البرتقال - 2 لتر", 6, 170.5),
            CatalogProduct("ماكسي مشروب غازي بطعم البرتقال - 400 مل", 12, 117.5),
            CatalogProduct("ماكسي مشروب غازي بطعم التفاح الاخضر - 1 لتر", 6, 117.5),
            CatalogProduct("ماكسي مشروب غازي بطعم التفاح الاخضر - 400 مل", 12, 117.5),
            CatalogProduct("ماكسي مشروب غازي بطعم الكولا - 1 لتر", 6, 117.5),
            CatalogProduct("ماكسي مشروب غازي بطعم الكولا - 2 لتر", 6, 170.5),
            CatalogProduct("ماكسي مشروب غازي بطعم الكولا - 400 مل", 12, 117.5),
            CatalogProduct("ماكسي مشروب غازي بطعم الليمون - 1 لتر", 6, 117.5),
            CatalogProduct("ماكسي مشروب غازي بطعم الليمون - 400 مل", 12, 117.5),
            CatalogProduct("ماكسي مشروب غازي بطعم الليمون النعناع - 400 مل", 12, 117.5),
            CatalogProduct("ماكسي مشروب غازي بطعم الليمون نعناع - 1 لتر", 6, 117.5)
        )

        val DEFAULT_MERCHANTS = listOf(
            MerchantProfile("01110149162", "ألبان الحرمين", "القاهرة - المرج - شارع صبري العربي متفرع من عبد الله رفاعي مدينة المستقبل، القليوبي للأثاث", "", "شركة الهدى للتجارة والتوزيع"),
            MerchantProfile("01014876177", "ألبان السبكي", "2 عبد الحليم محمود متفرع من أحمد عرابي عين شمس الشرقية بجوار مدرسة عين شمس بنين", "من 4 مساءاً إلى 11 مساءاً", "شركة الهدى للتجارة والتوزيع"),
            MerchantProfile("01080824761", "ألبان زاهر", "33 العصارة بجوار الدبسي للمصوغات، عزبة النخل، المرج", "على مدار اليوم", "شركة الهدى 2 (جملة الجملة)"),
            MerchantProfile("01112480106", "ألبان قزاز", "ش محمد نجيب بجوار شارع الجزيرة أمام مركز الجزيرة للسيارات، المرج", "", "شركة الهدى للتجارة والتوزيع"),
            MerchantProfile("01211291728", "أولاد عويس", "7 ش اللفاني متفرع من شارع أحمد عصمت عين شمس، جزارة الإخلاص - صيدلية شكري", "بعد العصر", "شركة الهدى للتجارة والتوزيع"),
            MerchantProfile("01111748271", "افندينا ماركت مدينة قباء", "7 شارع عثمان بن عفان متفرع من إبراهيم الخليل بجانب مستشفى قباء", "", "شركة الهدى للتجارة والتوزيع"),
            MerchantProfile("01096156964", "السائح ٢", "29 / شارع الازهر اول جمال الحرفين جسر السويس /عبن شمس, عين شمس, بجوار جزارة الازهر // البان زاهر", "", "شركة الهدى للتجارة والتوزيع"),
            MerchantProfile("01145781798", "سرجة الفتح", "شارع عزت باشا المطريه, المطرية, سرجة الفتح", "بعدالظهر", "شركة الهدى 2 (جملة الجملة)"),
            MerchantProfile("01020709546", "سرجة وعلافة الزهراء", "ش المركز الاجتماعي مع ش عبد الله رفاعي، المرج", "", "شركة الهدى للتجارة والتوزيع"),
            MerchantProfile("01228315740", "سوبر ماركت العلم", "القاهرة - المرج - اخر شارع الجمهورية من ناحية الدائري", "اي وقت خلال مواعيدالعمل", "شركة الهدى للتجارة والتوزيع"),
            MerchantProfile("01020098492", "عباد الرحمن", "19 / عبد الله رفاعي / المرج / القاهرة , المرج. صيدليه مالكي/ بجوار مصنع الموسكي", "علي مداراليوم", "شركة الهدى للتجارة والتوزيع"),
            MerchantProfile("01142173786", "فاتحة خير", "2 الامام الحسيني - المرج القديمه - المرج - مصطفى البدري", "", "شركة الهدى للتجارة والتوزيع"),
            MerchantProfile("01273251066", "كشك المحبه", "ش المهاجرين بجوار مستشفى اليوم الواحد-المرج القديمة", "", "شركة الهدى 2 (جملة الجملة)"),
            MerchantProfile("01144656994", "ماركت أولاد عرابي", "شارع الجديد متفرع من مؤسسة الزكاة أمام مدرسة الشرفا الجديدة، عين شمس، بجوار عالم سمسم", "", "شركة الهدى 2 (جملة الجملة)"),
            MerchantProfile("01022194244", "ماركت الحمد", "2 شارع الهادي البشير أمام فرن ياسين، عين شمس", "أي وقت على مدار اليوم", "شركة الهدى للتجارة والتوزيع"),
            MerchantProfile("01153634319", "ماركت الحواشي", "شارع مكة المرج، المرج", "", "شركة الهدى 2 (جملة الجملة)"),
            MerchantProfile("01069662922", "ماركت الفيروز", "15 أحمد عبد الحافظ، عين شمس، المطرية، محطة مترو عين شمس / منزل الحج جاد", "", "شركة الهدى للتجارة والتوزيع"),
            MerchantProfile("01027047447", "ماركت بلانكو", "شارع الجمهورية امام مترو المرج القديمة , المرج, ألبان اولاد حجاج", "من بعد 4العصر", "شركة الهدى للتجارة والتوزيع"),
            MerchantProfile("01111825013", "ماركت جنه", "اخر شارع العشرين تقاطع شارع البرج متفرع من شارع العشرين خلف حديقه بدر", "", "شركة الهدى للتجارة والتوزيع"),
            MerchantProfile("01146521980", "ياسين", "شارع مؤسسة الزكاة كفر الباشا، بجانب مدرسة طلائع الشرق الخاصة", "", "شركة الهدى للتجارة والتوزيع")
        )

        val DEFAULT_ALIASES = linkedMapOf(
            "بيورتي مياه طبيعيه 550 مل" to "بيورتي مياه طبيعية - 550 مل",
            "ماكسي اورجمدال مشروب غازيبطعم الاتاثامن 2 در" to "ماكسي اورجينال مشروب غازي بطعم الاناناس - 2 لتر",
            "ماكسي اورجيدال مشروب غازييطعم ليفون تعباع 0 2 تر" to "ماكسي اورجينال مشروب غازي بطعم ليمون نعناع - 2 لتر",
            "عاكسي هعشتروب غازي بطعم الكولا 2 امر" to "ماكسي مشروب غازي بطعم الكولا - 2 لتر",
            "ماكسي اورجيثال مشروب غازيبطعم البرتقال 2 تر" to "ماكسي اورجينال مشروب غازي بطعم البرتقال - 2 لتر",
            "اونا عصير كوكتيل 200 مل" to "اونا عصير كوكتيل - 200 مل",
            "اونا عصير مانجو 200 مل 8 م" to "اونا عصير مانجو - 200 مل",
            "اونا عصير جوافه 200 مل" to "اونا عصير جوافة - 200 مل",
            "اونا عصير تقاح 200 عل" to "اونا عصير تفاح - 200 مل",
            "لموزتي مياه طبيعيه 550 مل" to "بيورتي مياه طبيعية - 550 مل",
            "يبورتي مياه طبيعيه 1.5 لتر" to "بيورتي مياه طبيعية - 1.5 لتر",
            "ماكسي متروب غازي بطعمالتفاح الاخضر 400 مل" to "ماكسي مشروب غازي بطعم التفاح الاخضر - 400 مل",
            "شعير بطعم الالاناس ماكمسيمتروب 1 لمر" to "ماكسي مشروب شعير بطعم الاناناس - 1 لتر",
            "بيورتي مياه طبيعيه 550 ملحم" to "بيورتي مياه طبيعية - 550 مل",
            "بيوزتي مياد طبيعيه 1.5 ار" to "بيورتي مياه طبيعية - 1.5 لتر",
            "ثوب مشروب غازي بطعم الليمون 2در" to "توب مشروب غازي بطعم الليمون - 2 لتر",
            "توب مشروب غازي بطعم البرتقال 0 2مر" to "توب مشروب غازي بطعم البرتقال - 2 لتر",
            "توب مشروب غاذي بطعم التفاح 2 ار" to "توب مشروب غازي بطعم التفاح - 2 لتر",
            "توب مشروب غازي يطعمالتفاح الاجمر 2 لدر" to "توب مشروب غازي بطعم التفاح الاحمر - 2 لتر",
            "توب مشروب شعير بطعم الطائاصس 0 2مر" to "توب مشروب شعير بطعم الاناناس - 2 لتر",
            "ماكسي عشروب شعيزبطعم الاتائناس 1 ار" to "ماكسي مشروب شعير بطعم الاناناس - 1 لتر",
            "بيورتي مياه طبيعيه 1.5 لشر" to "بيورتي مياه طبيعية - 1.5 لتر",
            "بيورثي مياه طبيعيه 550 مل" to "بيورتي مياه طبيعية - 550 مل",
            "سينا كولا مشروب غازي اكسثراشعير انائاس 400 مل" to "سينا كولا مشروب غازي اكسترا شعير اناناس - 400 مل",
            "ماكسي اورجينال مشروب غازيبطعم ليمون تقناع 2 لدر" to "ماكسي اورجينال مشروب غازي بطعم ليمون نعناع - 2 لتر",
            "ماكسي مشروب غازي بطعم الكولا 2 لدر" to "ماكسي مشروب غازي بطعم الكولا - 2 لتر",
            "تويست مشروب طاقه بطعمالدوث وجوز الهند 250 مل" to "تويست مشروب طاقة بطعم التوت وجوز الهند - 250 مل",
            "اكوا دلتا مياه طبيعيه 600 مل" to "اكوا دلتا مياه طبيعية - 600 مل",
            "ماكسي مشروب غازي بطعمالليمون نعناع 11 لتر" to "ماكسي مشروب غازي بطعم الليمون نعناع - 1 لتر",
            "ماكسي مشروب غازي بطعمالليمون النعناع 400 مل" to "ماكسي مشروب غازي بطعم الليمون النعناع - 400 مل",
            "ماكسي مشروب غازي بطعم الكولا1 7 لتر" to "ماكسي مشروب غازي بطعم الكولا - 1 لتر",
            "ماكسي مشروب عازي بطعم الكولا 2 لقر" to "ماكسي مشروب غازي بطعم الكولا - 2 لتر",
            "ماكسي اورجيتال مشروب غازيبطعم الاناناس 2 لتر" to "ماكسي اورجينال مشروب غازي بطعم الاناناس - 2 لتر",
            "ماكسي مشروب غازي بطعم الاثاناس. 0 مل" to "ماكسي مشروب غازي بطعم الاناناس - 400 مل",
            "ماكسي مشروب غازي بطعمالليمون التعناع 400 مل" to "ماكسي مشروب غازي بطعم الليمون النعناع - 400 مل",
            "تويست مشروب طاقه بطعمالتوت وجوز الهتد 250 مل" to "تويست مشروب طاقة بطعم التوت وجوز الهند - 250 مل",
            "لويست مشروب طاقه 250 مل" to "تويست مشروب طاقة - 250 مل",
            "ماكسي مشروب غازي يطعم الاناناس 0 مل" to "ماكسي مشروب غازي بطعم الاناناس - 400 مل",
            "ماكسي اورجينال مشروب غازيبطعم ليمون تعناع 2 لتر" to "ماكسي اورجينال مشروب غازي بطعم ليمون نعناع - 2 لتر",
            "ماكسي اورجيدال مشروب غازيبطعم الاثاناس 2 تبر" to "ماكسي اورجينال مشروب غازي بطعم الاناناس - 2 لتر",
            "ماكسي مشروب غازي بطعم الكولا 1 لتر" to "ماكسي مشروب غازي بطعم الكولا - 1 لتر",
            "بيج مشروب غازي بطعم الكولا 350 مل" to "بيج مشروب غازي بطعم الكولا - 360 مل",
            "ماكسي مشروب غازي بطعم الليمون 1 لتر" to "ماكسي مشروب غازي بطعم الليمون - 1 لتر",
            "ماكسي اورجيدال مشروب غازيبطعم الليمون 2 لتر" to "ماكسي اورجينال مشروب غازي بطعم الليمون - 2 لتر",
            "ماكسي مشروب غازي بطعم البرتقال 2 لدر" to "ماكسي اورجينال مشروب غازي بطعم البرتقال - 2 لتر",
            "ماكسي مشروب شهيرز بطعم الاثاناصس 1 لتر" to "ماكسي مشروب شعير بطعم الاناناس - 1 لتر",
            "لوبست مشروب طاظه 250 هل" to "تويست مشروب طاقة - 250 مل",
            "اكوا دلنا مياه طبيعيه 600 مل" to "اكوا دلتا مياه طبيعية - 600 مل",
            "توب مشروب غازي بطعم الليمون 0 مل" to "توب مشروب غازي بطعم الليمون - 350 مل",
            "توب مشروب غازي بطعم التفاحالاخضر 350 مل" to "توب مشروب غازي بطعم التفاح الاخضر - 350 مل",
            "توب مشروب غازي بطعمالليمون النعاع 350 مل" to "توب مشروب غازي بطعم الليمون النعناع - 350 مل",
            "سينا كولا مشروب غازي اكستراشعير اناناس 400 مل" to "سينا كولا مشروب غازي اكسترا شعير اناناس - 400 مل",
            "توب مشروب غازي بطعم البرتقال 0 مل" to "توب مشروب غازي بطعم البرتقال - 350 مل",
            "توب مشروب غازي بطعم الكولا 350 مل" to "توب مشروب غازي بطعم الكولا - 350 مل",
            "توب مشروب شعير بطعم الاثاناس 0 مل" to "توب مشروب شعير بطعم الاناناس - 350 مل",
            "تويست مشروب طاقه بطعمالدوت وجوز الهند 250 مل" to "تويست مشروب طاقة بطعم التوت وجوز الهند - 250 مل",
            "ماكسي مشروب غازي بطعم الليمون 0 مل" to "ماكسي مشروب غازي بطعم الليمون - 400 مل",
            "ماكسي متشروب غازي بطعم الكولا 2 لدر" to "ماكسي مشروب غازي بطعم الكولا - 2 لتر",
            "ماكسي مشروب غازي بطعمالتفاح الاخضر 1 لدر" to "ماكسي مشروب غازي بطعم التفاح الاخضر - 1 لتر",
            "ماكسي مشروب غازي بطعم الكولا 0 مل" to "ماكسي مشروب غازي بطعم الكولا - 400 مل",
            "ماكسي مشروب غازي بطعمالليمون النمناع 400 مل" to "ماكسي مشروب غازي بطعم الليمون النعناع - 400 مل",
            "ماكسي مشروب غازي بطعم الليمون لتر" to "ماكسي مشروب غازي بطعم الليمون - 1 لتر",
            "ماكسي مشروب غازي بطعم البرتقال 1 لتر" to "ماكسي مشروب غازي بطعم البرتقال - 1 لتر",
            "ماكسي مشروب غازي بطعم الاثاناس 0 مل" to "ماكسي مشروب غازي بطعم الاناناس - 400 مل",
            "ماكسي مشروب غازي بطعم الكولا 1 لدر" to "ماكسي مشروب غازي بطعم الكولا - 1 لتر",
            "ماكسي اورجيدال مشروب غازيبطعم الاناناس 2 لتر" to "ماكسي اورجينال مشروب غازي بطعم الاناناس - 2 لتر",
            "ماكسي مشروب شعير بطعم الاثاناس 0 لمر" to "ماكسي مشروب شعير بطعم الاناناس - 1 لتر",
            "فولت مشروب طاقه 200 مل" to "فولت مشروب طاقة - 200 مل",
            "نيح مثروب غازي بطعم اليرتقال 0 مل" to "بيج مشروب غازي بطعم البرتقال - 360 مل",
            "ماكسي مشروب غازي يظعم الكولا 1 لدر" to "ماكسي مشروب غازي بطعم الكولا - 1 لتر",
            "ماكسي مشروب غازي بطعمالليمون النعداع 400 مل" to "ماكسي مشروب غازي بطعم الليمون النعناع - 400 مل",
            "ماكسي متروب غازي بطعم الاثالاس 0 مل" to "ماكسي مشروب غازي بطعم الاناناس - 400 مل",
            "ماكمي مشروب غازي بطعم الليمون 0 مل" to "ماكسي مشروب غازي بطعم الليمون - 400 مل",
            "هاكسي مشتروب غازي بطعم الكولا 0 مل" to "ماكسي مشروب غازي بطعم الكولا - 400 مل",
            "فولت متروب طاقه 300 مل" to "فولت مشروب طاقة - 300 مل",
            "ماكسي مشروب غازي يطعم الكولا 0 مل" to "ماكسي مشروب غازي بطعم الكولا - 400 مل",
            "ماكسي مشنروب غازي بطعمالليمون النعناع 400 مل" to "ماكسي مشروب غازي بطعم الليمون النعناع - 400 مل",
            "ماكسي مشروب غازي بطعم الاتاناس 0 ملحم" to "ماكسي مشروب غازي بطعم الاناناس - 400 مل",
            "ماكسي مشروب غازي بطعمالتفاح الاخضر 400 مل" to "ماكسي مشروب غازي بطعم التفاح الاخضر - 400 مل",
            "ماكسي مشروب غازي بظعم الكولا 2 بر" to "ماكسي مشروب غازي بطعم الكولا - 2 لتر",
            "نيوزتي مياه طبيعيه 1 5 ر" to "بيورتي مياه طبيعية - 1.5 لتر",
            "ماكسي مشروب غاني يطعم الكولا 0 مل" to "ماكسي مشروب غازي بطعم الكولا - 400 مل",
            "ماكسي مشروب غازي بطعم الكولا 2 لتر" to "ماكسي مشروب غازي بطعم الكولا - 2 لتر",
            "بيج مشروب غازي بطعم البرتقال 0 مل" to "بيج مشروب غازي بطعم البرتقال - 360 مل",
            "بيج مشروب غازي بطعم الكولا 0 360 عل" to "بيج مشروب غازي بطعم الكولا - 360 مل",
            "بيج متروب غازي بطعم التفاحالالحضر 360 مل" to "بيج مشروب غازي بطعم التفاح الاخضر - 360 مل",
            "بيورتي مياه طبيعيه 1.5 ر" to "بيورتي مياه طبيعية - 1.5 لتر",
            "توب مشروب غازي يطعم الفاح 0 2 لتر" to "توب مشروب غازي بطعم التفاح - 2 لتر",
            "لوب مشروب غازي بطعم الكولا 350 عل" to "توب مشروب غازي بطعم الكولا - 350 مل",
            "توب متروب غازي بطعم البرتقال 0مل" to "توب مشروب غازي بطعم البرتقال - 350 مل",
            "ثوب مشروب غازي يطعم الكولا 2 لعر" to "توب مشروب غازي بطعم الكولا - 2 لتر",
            "توب مشروب غازي بظعمالدفاح الاخحضر 11 01 لتروم" to "توب مشروب غازي بطعم التفاح الاخضر - 1 لتر",
            "لوب مشروب غازي بطعم الكولا 7 لتر" to "توب مشروب غازي بطعم الكولا - 1 لتر",
            "توب متروب غازي بطعم البرتقال 1 لعر" to "توب مشروب غازي بطعم البرتقال - 1 لتر",
            "توب مشروب غازي بطعمالليعون السناع 350 مل" to "توب مشروب غازي بطعم الليمون النعناع - 350 مل",
            "توب مشروب غازي بطعم البرتقال 2 لتر" to "توب مشروب غازي بطعم البرتقال - 2 لتر",
            "توب هشروب شعير بطعم الانائاس 10 لتر" to "توب مشروب شعير بطعم الاناناس - 1 لتر",
            "توب متروب تعير بطعم الاتاناس 2 مر" to "توب مشروب شعير بطعم الاناناس - 2 لتر",
            "بيوزتي مياه طبيعيه 1.5 ار" to "بيورتي مياه طبيعية - 1.5 لتر",
            "بيوزتي هياه طبيعيه 550 مل" to "بيورتي مياه طبيعية - 550 مل",
            "بيج مشروب غازي يطعم البرتقال 0 مل" to "بيج مشروب غازي بطعم البرتقال - 360 مل",
            "بيج مشروب قازي يطعم الكولا 360 هل" to "بيج مشروب غازي بطعم الكولا - 360 مل",
            "بيج قريش متروب غازيبطعم اللبموناده 3640 ملم" to "بيج فريش مشروب غازي بطعم الليمونادة - 360 مل",
            "ماكسي متروب غازي بطعم الكولا 2 احر" to "ماكسي مشروب غازي بطعم الكولا - 2 لتر",
            "ماكمي مشروب غازي يطعم الكولا 0 مل" to "ماكسي مشروب غازي بطعم الكولا - 400 مل",
            "عاكسي اورجيئنال مشروب غازييطعم ليمون تناع 2رجام" to "ماكسي اورجينال مشروب غازي بطعم ليمون نعناع - 2 لتر",
            "ماكسي اورجيئال مشروب غازيبطعم للليمون 2 تر" to "ماكسي اورجينال مشروب غازي بطعم الليمون - 2 لتر",
            "توبيست متروب طاقه يطعمالتوت وجوز الهدد 250 هل" to "تويست مشروب طاقة بطعم التوت وجوز الهند - 250 مل",
            "ماكسي مشروب غازي بطعمالكولا 2 تر" to "ماكسي مشروب غازي بطعم الكولا - 2 لتر",
            "ماكسي اورجيتال مشروب غازيبطعم الاثاناس 2 فر" to "ماكسي اورجينال مشروب غازي بطعم الاناناس - 2 لتر",
            "هماكسي اورجينال منروب خازيبطعم البرتقال 2 لتر" to "ماكسي اورجينال مشروب غازي بطعم البرتقال - 2 لتر",
            "ماكسي متروب غازي بطعم الكولا 0 مل" to "ماكسي مشروب غازي بطعم الكولا - 400 مل",
            "ماكمسي متروب غاذي يطعم الامالاس 0 مل" to "ماكسي مشروب غازي بطعم الاناناس - 400 مل",
            "ببؤزلي مياه طبيعيه 1.5 تر" to "بيورتي مياه طبيعية - 1.5 لتر",
            "بيوزتي مياه طبيعيه 550 مل" to "بيورتي مياه طبيعية - 550 مل",
            "ماكسي مشروب غازي يطعمالليمون تقناع 11 ادر" to "ماكسي مشروب غازي بطعم الليمون نعناع - 1 لتر",
            "بيج مشروب غازي بطعم الكولا 0 360 هل" to "بيج مشروب غازي بطعم الكولا - 360 مل",
            "ماكسي هشروب غازي بطعمالليمون النناع 400 مل" to "ماكسي مشروب غازي بطعم الليمون النعناع - 400 مل",
            "قولت مشروب طاقه 200 مل" to "فولت مشروب طاقة - 200 مل",
            "بيورتي مياه طبيعيه 1.5 لتر" to "بيورتي مياه طبيعية - 1.5 لتر",
            "ماكمي مثروب غازي بطعم الكولا 1 امر" to "ماكسي مشروب غازي بطعم الكولا - 1 لتر",
            "تويست متروب طاقه بطعمالتوت وجوز الهند 250 هل" to "تويست مشروب طاقة بطعم التوت وجوز الهند - 250 مل",
            "فولت متشروب طاقه 200 مل 8" to "فولت مشروب طاقة - 200 مل",
            "بيوزتي مياه طبيعيه 1.5 تر" to "بيورتي مياه طبيعية - 1.5 لتر",
            "ماكسي مشروب غاذي بطعمالليحون تناع 1 احر" to "ماكسي مشروب غازي بطعم الليمون نعناع - 1 لتر",
            "ماكسي مدروب غازي بطعم البرتقال 1 تر" to "ماكسي مشروب غازي بطعم البرتقال - 1 لتر",
            "ماكسي هشروب غازي بطعم الليمون 11 تر" to "ماكسي مشروب غازي بطعم الليمون - 1 لتر",
            "ماكسي اورجينال متروب غازيبطعم الاتاناس 2 مر" to "ماكسي اورجينال مشروب غازي بطعم الاناناس - 2 لتر",
            "ماكني مشروب غازي يطعمالتفاجح الاخحضر 11 لئر" to "ماكسي مشروب غازي بطعم التفاح الاخضر - 1 لتر",
            "ماكسي متروب غازي بطعمالليمون النسناع 400 مل" to "ماكسي مشروب غازي بطعم الليمون النعناع - 400 مل",
            "ماكسي متروب غاذي بطعم الكولا 2 مر" to "ماكسي مشروب غازي بطعم الكولا - 2 لتر",
            "ماكسي مشروب شعير يطعم الانائاس 1 لتر" to "ماكسي مشروب شعير بطعم الاناناس - 1 لتر",
            "ثويمست متروب طاقه بطعمالعوث وجوز الهند 0 250 هل" to "تويست مشروب طاقة بطعم التوت وجوز الهند - 250 مل",
            "تويمت متروب حلاقه بطعمالتوث وجوز الهند 250 مل" to "تويست مشروب طاقة بطعم التوت وجوز الهند - 250 مل",
            "بيورتي مياه طبيعيه 1.5 لمرج عم9 0" to "بيورتي مياه طبيعية - 1.5 لتر",
            "بيورتي هياده طبيعيه 550 7 0 عل" to "بيورتي مياه طبيعية - 550 مل",
            "اونا عصير مالجع 200مل3.0" to "اونا عصير مانجو - 200 مل",
            "200 اونا عصير تفاح مل20 م" to "اونا عصير تفاح - 200 مل",
            "اونا عصير كوكثيل 200 مل10 جم 1" to "اونا عصير كوكتيل - 200 مل",
            "اونا عصير جواقه 200 مل10 جع 1" to "اونا عصير جوافة - 200 مل",
            "نوزرتي مياه طبيعيه 1.5 ر" to "بيورتي مياه طبيعية - 1.5 لتر",
            "نيوزتي مياه طبيعيه 1.5 ار" to "بيورتي مياه طبيعية - 1.5 لتر",
            "لويست مشروب طاقه 250 هل" to "تويست مشروب طاقة - 250 مل",
            "التسناع 400 عل" to "ماكسي مشروب غازي بطعم الليمون النعناع - 400 مل"
        )

        private val FILLER_WORDS = setOf(
            "مشروب", "غازي", "بطعم", "طعم", "مياه", "طبيعيه", "عصير", "طاقه",
            "اورجينال", "اكسترا", "فريش", "مل", "لتر", "م", "ج", "جم", "من", "في", "و"
        )

        private val BRAND_PATTERNS = linkedMapOf(
            "ماكسي" to listOf("ماكسي", "ماكس", "ماكي", "ماكسيى", "باكسي", "عاكسي", "ماكمي", "هاكسي", "ماكمسي", "هماكسي", "ماكني"),
            "توب" to listOf("توب", "نوب", "ثوب", "لوب", "بوب"),
            "بيج" to listOf("بيج", "بيح", "بيخ", "نيج", "نيح"),
            "بيورتي" to listOf("بيورتي", "بيورني", "بيوري", "بيورت", "نيورتي", "بيور", "يبورتي", "بيوزتي", "بيورثي", "نيوزتي", "نوزرتي", "لموزتي", "ببؤزلي"),
            "اكوا دلتا" to listOf("اكوا", "دلتا", "اكوادلتا", "اكو", "دلنا"),
            "سينا كولا" to listOf("سينا", "سيناكولا"),
            "فولت" to listOf("فولت", "فولن", "فولث", "مولت", "قولت"),
            "تويست" to listOf("تويست", "تويس", "نويست", "توسيت", "تويسن", "لويست", "لوبست", "توبيست", "ثويمست", "تويمت"),
            "اونا" to listOf("اونا", "اونة", "اوبا", "أونا")
        )

        private val FLAVOR_PATTERNS = linkedMapOf(
            "كولا" to listOf("كولا", "الكولا", "كول"),
            "ليمون" to listOf("ليمون", "الليمون", "ليمو", "ليموناده", "الليموناده", "اللبموناده", "ليفون", "ليعون", "ليحون"),
            "نعناع" to listOf("نعناع", "النعناع", "نعنا", "تقناع", "تعباع", "تعناع", "النمناع", "النعداع", "السناع", "النسناع", "النناع", "تناع", "التسناع", "النساع"),
            "تفاح" to listOf("تفاح", "التفاح", "نفاع", "تقاح", "الفاح", "الدفاح", "التفاجح"),
            "اخضر" to listOf("اخضر", "الاخضر", "خضر", "الاخحضر", "الالحضر"),
            "احمر" to listOf("احمر", "الاحمر", "حمر", "الاجمر"),
            "برتقال" to listOf("برتقال", "البرتقال", "برتقا", "برنقال", "اليرتقال"),
            "اناناس" to listOf("اناناس", "الاناناس", "انانا", "أناناس", "الاتاناس", "الاثاناس", "الاثالاس", "الانائاس", "الامالاس", "الاتائناس", "الطائاصس"),
            "شعير" to listOf("شعير", "الشعير", "شعي", "شعيز", "شهيرز", "تعير"),
            "توت" to listOf("توت", "التوت", "جوز", "الهند", "هند", "الهدد", "الدوث", "الدوت", "العوث", "التوث"),
            "مانجو" to listOf("مانجو", "مانج", "مانحو", "مالجع"),
            "جوافه" to listOf("جوافه", "جوافة", "حوافه", "جواف", "جواقه"),
            "كوكتيل" to listOf("كوكتيل", "كوكنيل", "كوكتي", "كوكثيل")
        )

        private val ARABIC_MONTHS = linkedMapOf(
            "يناير" to 1, "ينابر" to 1, "بنابر" to 1, "كانون الثاني" to 1, "jan" to 1,
            "فبراير" to 2, "فبرابر" to 2, "شباط" to 2, "feb" to 2,
            "مارس" to 3, "اذار" to 3, "mar" to 3,
            "ابريل" to 4, "ابربل" to 4, "نيسان" to 4, "apr" to 4,
            "مايو" to 5, "مابو" to 5, "ايار" to 5, "may" to 5,
            "يونيو" to 6, "يونيه" to 6, "بونيو" to 6, "حزيران" to 6, "jun" to 6,
            "يوليو" to 7, "يوليه" to 7, "بوليو" to 7, "يولبو" to 7, "تموز" to 7, "jul" to 7,
            "اغسطس" to 8, "اعسطس" to 8, "اغطس" to 8, "اغسط" to 8, "اغس" to 8, "غسطس" to 8, "اسطس" to 8, "افسطس" to 8, "اقسطس" to 8, "اعسط" to 8, "اغسطبس" to 8, "اغسطن" to 8, "اغسظس" to 8, "اغسطص" to 8, "اعسطص" to 8, "اغسطوس" to 8, "اغطوس" to 8, "اغسطش" to 8, "اطسطس" to 8, "افسط" to 8, "اقسط" to 8, "غسط" to 8, "غطس" to 8, "سطص" to 8, "اب" to 8, "aug" to 8,
            "سبتمبر" to 9, "سبتمبو" to 9, "ايلول" to 9, "sep" to 9,
            "اكتوبر" to 10, "اكثوبر" to 10, "تشرين الاول" to 10, "oct" to 10,
            "نوفمبر" to 11, "نوفمبو" to 11, "تشرين الثاني" to 11, "nov" to 11,
            "ديسمبر" to 12, "دبسمبو" to 12, "كانون الاول" to 12, "dec" to 12
        )

        // ==================== STRICT EGYPTIAN PHONE ENGINE ====================
        /**
         * Normalizes any Egyptian mobile string (with +20, 0020, 20, missing leading 0,
         * Arabic-Indic digits, spaces/dashes, or OCR letter-to-digit lookalikes) into
         * canonical 11-digit `01[0125]XXXXXXXX`.
         */
        fun normalizeEgyptianPhone(raw: String): String {
            if (raw.isBlank()) return ""
            val mapped = toAsciiDigits(raw)
                .replace('O', '0').replace('o', '0').replace('D', '0').replace('Q', '0')
                .replace('l', '1').replace('I', '1').replace('|', '1').replace('!', '1')
                .replace('Z', '2').replace('z', '2')
                .replace('S', '5').replace('s', '5')
                .replace('G', '6').replace('b', '6')
                .replace('T', '7')
                .replace('B', '8')
                .replace('g', '9').replace('q', '9')
            val digits = mapped.replace(Regex("[^0-9]"), "")
            if (digits.isBlank()) return ""

            // 1. Exact 01[0125] + 8 digits anywhere
            Regex("(?:0020|20)?(01[0125]\\d{8})").find(digits)?.let { return it.groupValues[1] }
            // 2. Country code 20 followed by 1[0125] + 8 digits (like +201112480106)
            Regex("(?:00)?20(1[0125]\\d{8})").find(digits)?.let { return "0" + it.groupValues[1] }
            // 3. 10-digit Egyptian mobile missing leading zero (like 1069662922)
            Regex("^(1[0125]\\d{8})$").find(digits)?.let { return "0" + it.groupValues[1] }
            // 4. Embedded 10-digit Egyptian mobile inside noisy string
            Regex("(1[0125]\\d{8})").find(digits)?.let { return "0" + it.groupValues[1] }

            return if (digits.length >= 11) digits.takeLast(11) else digits
        }

        fun isValidEgyptianMobile(phone: String): Boolean =
            Regex("^01[0125]\\d{8}$").matches(phone.trim())

        fun editDistance(a: String, b: String): Int = levenshtein(a, b)

        fun hammingDistance(a: String, b: String): Int {
            if (a.length != b.length) return 99
            var diff = 0
            for (i in a.indices) if (a[i] != b[i]) diff++
            return diff
        }

        /**
         * Guard against alias table poisoning (prevents short/generic OCR noise like "0 مل", "لتر", "رجم").
         */
        fun isSafeAliasKey(normKey: String): Boolean {
            val k = normKey.trim()
            if (k.length < 8) return false
            val brand = detectBrand(k)
            val flavors = detectFlavors(k)
            if (brand.isNotBlank() || flavors.isNotEmpty()) return true
            // Also allow learning new/custom catalog products outside the 9 hardcoded brands
            val meaningfulTokens = k.split(" ").filter { it.length >= 3 && it !in FILLER_WORDS }
            return k.length >= 10 && meaningfulTokens.size >= 2
        }

        fun parseArabicDateTime(arabicRaw: String, latinRaw: String = ""): ParsedDateTime {
            val latinClean = toAsciiDigits(latinRaw.ifBlank { arabicRaw })
                .replace("O", "0").replace("o", "0").replace("l", "1").replace("I", "1")
            val bothNums = "$latinClean ${toAsciiDigits(arabicRaw)}"

            var timeHm = ""
            val timeM = Regex("(?<!\\d)([01]?\\d|2[0-3])\\s*[:;.]\\s*([0-5]\\d)(?!\\d)").find(bothNums)
            if (timeM != null) {
                timeHm = String.format(Locale.US, "%02d:%02d", timeM.groupValues[1].toInt(), timeM.groupValues[2].toInt())
            } else {
                val afterYr = Regex("20\\d{2}\\s+([01]\\d|2[0-3])([0-5]\\d)(?!\\d)").find(bothNums)
                if (afterYr != null) {
                    timeHm = "${afterYr.groupValues[1]}:${afterYr.groupValues[2]}"
                } else {
                    // Handle RTL BiDi order where 4-digit time appears BEFORE year e.g. "0721 2026"
                    val beforeYr = Regex("(?<!\\d)([01]\\d|2[0-3])([0-5]\\d)\\s+20\\d{2}").find(bothNums)
                    if (beforeYr != null) {
                        timeHm = "${beforeYr.groupValues[1]}:${beforeYr.groupValues[2]}"
                    }
                }
            }

            val isoM = Regex("(20\\d{2})[-/](\\d{1,2})[-/](\\d{1,2})").find(bothNums)
            if (isoM != null) {
                val y = isoM.groupValues[1].toInt()
                val m = isoM.groupValues[2].toInt().coerceIn(1, 12)
                val d = isoM.groupValues[3].toInt().coerceIn(1, 31)
                return ParsedDateTime(String.format(Locale.US, "%04d-%02d-%02d", y, m, d), timeHm)
            }

            val dmyM = Regex("\\b(\\d{1,2})[-/](\\d{1,2})[-/](20\\d{2})\\b").find(bothNums)
            if (dmyM != null) {
                val d = dmyM.groupValues[1].toInt().coerceIn(1, 31)
                val m = dmyM.groupValues[2].toInt().coerceIn(1, 12)
                val y = dmyM.groupValues[3].toInt()
                return ParsedDateTime(String.format(Locale.US, "%04d-%02d-%02d", y, m, d), timeHm)
            }

            val normAr = normalizeArabic("$arabicRaw $latinRaw").lowercase()
            var month = 0
            for ((k, num) in ARABIC_MONTHS) {
                if (normAr.contains(k)) { month = num; break }
            }
            if (month == 0) {
                val rawWords = normAr.split(" ").filter { it.isNotBlank() }
                val candWords = mutableListOf<String>()
                for (i in rawWords.indices) {
                    if (rawWords[i].length >= 3) candWords.add(rawWords[i])
                    if (i + 1 < rawWords.size && rawWords[i].length <= 4 && rawWords[i + 1].length <= 4) {
                        candWords.add(rawWords[i] + rawWords[i + 1])
                    }
                }
                var bestDist = 99
                for (w in candWords) {
                    for ((k, num) in ARABIC_MONTHS) {
                        if (k.length < 4) continue
                        val d = levenshtein(w, k)
                        val maxAllowed = if (k.length >= 5) 2 else 1
                        if (d <= maxAllowed && d < bestDist) { bestDist = d; month = num }
                    }
                }
            }

            val year = Regex("\\b(20\\d{2})\\b").find(bothNums)?.groupValues?.get(1)?.toIntOrNull() ?: 0

            val strippedForDay = latinClean
                .replace(Regex("([01]?\\d|2[0-3])\\s*[:;.]\\s*[0-5]\\d"), " ")
                .replace(Regex("(?<!\\d)([01]\\d|2[0-3])[0-5]\\d(?=\\s+20\\d{2})"), " ")
                .replace(Regex("\\b20\\d{2}\\b"), " ")
            val strippedAr = toAsciiDigits(arabicRaw)
                .replace(Regex("([01]?\\d|2[0-3])\\s*[:;.]\\s*[0-5]\\d"), " ")
                .replace(Regex("\\b20\\d{2}\\b"), " ")
            val twoDigitDayRe = Regex("(?<!\\d)(0[1-9]|[12]\\d|3[01])(?!\\d)")
            val oneOrTwoDayRe = Regex("(?<!\\d)([0-3]?\\d)(?!\\d)")
            val latTwoDigit = twoDigitDayRe.findAll(strippedForDay)
                .mapNotNull { it.groupValues[1].toIntOrNull() }
                .filter { it in 1..31 }.toList()
            val arTwoDigit = twoDigitDayRe.findAll(strippedAr)
                .mapNotNull { it.groupValues[1].toIntOrNull() }
                .filter { it in 1..31 }.toList()
            val latAny = oneOrTwoDayRe.findAll(strippedForDay)
                .mapNotNull { it.groupValues[1].toIntOrNull() }
                .firstOrNull { it in 1..31 } ?: 0
            val arAny = oneOrTwoDayRe.findAll(strippedAr)
                .mapNotNull { it.groupValues[1].toIntOrNull() }
                .firstOrNull { it in 1..31 } ?: 0
            val day = when {
                latTwoDigit.any { it >= 10 } -> latTwoDigit.first { it >= 10 }
                arTwoDigit.any { it >= 10 } -> arTwoDigit.first { it >= 10 }
                latTwoDigit.isNotEmpty() -> latTwoDigit.first()
                arTwoDigit.isNotEmpty() -> arTwoDigit.first()
                latAny in 10..31 -> latAny
                arAny in 10..31 -> arAny
                latAny in 1..31 -> latAny
                else -> arAny
            }

            val dateIso = if (year in 2020..2035 && month in 1..12 && day in 1..31) {
                String.format(Locale.US, "%04d-%02d-%02d", year, month, day)
            } else ""

            return ParsedDateTime(dateIso, timeHm)
        }

        fun parseArabicDateToIso(rawDate: String): String = parseArabicDateTime(rawDate, "").dateIso

        fun parseAttributes(name: String): ProductAttributes {
            val norm = normalizeArabic(name)
            val detectedBrand = detectBrand(norm)
            val brand = if (detectedBrand.isNotBlank()) {
                when (detectedBrand) {
                    "اكوا دلتا" -> "أكوا دلتا"
                    "اونا" -> "أونا"
                    else -> detectedBrand
                }
            } else {
                name.trim().split(Regex("\\s+")).firstOrNull()?.take(18)?.ifBlank { "أخرى" } ?: "أخرى"
            }

            val category = when {
                norm.contains("مياه") || norm.contains("بيورتي") || norm.contains("اكوا") -> "مياه طبيعية"
                norm.contains("طاقه") || norm.contains("فولت") || norm.contains("تويست") -> "مشروب طاقة"
                norm.contains("عصير") || norm.contains("اونا") -> "عصير"
                norm.contains("شعير") -> "شعير"
                norm.contains("غازي") || brand in listOf("توب", "ماكسي", "بيج", "سينا كولا") -> "مشروب غازي"
                else -> "أخرى"
            }

            val sizeNum = extractSizeNumber(name)
            val sizeLabel = if (sizeNum.isNotBlank()) {
                val nVal = sizeNum.toDoubleOrNull() ?: 0.0
                val isLiter = norm.contains("لتر") || (nVal > 0.0 && nVal <= 5.0)
                if (isLiter) "$sizeNum لتر" else "$sizeNum مل"
            } else "غير محدد"

            val flavors = detectFlavors(norm)
            val flavor = when {
                category == "مياه طبيعية" -> "مياه طبيعية"
                flavors.contains("توت") -> "توت وجوز هند"
                flavors.contains("ليمون") && flavors.contains("نعناع") -> "ليمون نعناع"
                flavors.contains("شعير") && flavors.contains("اناناس") -> "شعير أناناس"
                flavors.contains("تفاح") && flavors.contains("اخضر") -> "تفاح أخضر"
                flavors.contains("تفاح") && flavors.contains("احمر") -> "تفاح أحمر"
                flavors.contains("تفاح") -> "تفاح"
                flavors.contains("كولا") -> "كولا"
                flavors.contains("ليمون") -> "ليمون"
                flavors.contains("برتقال") -> "برتقال"
                flavors.contains("اناناس") -> "أناناس"
                flavors.contains("مانجو") -> "مانجو"
                flavors.contains("جوافه") -> "جوافة"
                flavors.contains("كوكتيل") -> "كوكتيل"
                flavors.contains("شعير") -> "شعير"
                category == "مشروب طاقة" -> "طاقة كلاسيك"
                else -> "عادي"
            }

            return ProductAttributes(brand, category, sizeLabel, flavor)
        }

        fun toAsciiDigits(input: String): String {
            val sb = StringBuilder(input.length)
            for (ch in input) {
                when (ch) {
                    in '٠'..'٩' -> sb.append(('0'.code + (ch.code - '٠'.code)).toChar())
                    in '۰'..'۹' -> sb.append(('0'.code + (ch.code - '۰'.code)).toChar())
                    else -> sb.append(ch)
                }
            }
            return sb.toString()
        }

        fun normalizeArabic(input: String): String {
            return toAsciiDigits(input)
                .replace(Regex("(\\d)[,،](\\d)"), "$1.$2")
                .replace(Regex("لتر\\s*ج\\s*\\.?\\s*م?"), "لتر")
                .replace(Regex("مل\\s*ج\\s*\\.?\\s*م?"), "مل")
                .replace(Regex("\\s+ج\\s*\\.?\\s*م?\\s*$"), "")
                .replace(Regex("[أإآ]"), "ا")
                .replace("ة", "ه")
                .replace("ى", "ي")
                .replace(Regex("[\\u064B-\\u0652\\u0640]"), "")
                .replace(Regex("[\\u060C\\u061B\\u061F]"), " ")
                .replace(Regex("[^\\u0600-\\u06FFa-zA-Z0-9.\\s-]"), " ")
                .replace("-", " ")
                .replace(Regex("\\s+"), " ")
                .trim()
        }

        fun normalizeForAlias(input: String): String = normalizeArabic(input).lowercase()

        fun cleanDisplayProductName(raw: String): String {
            var s = toAsciiDigits(raw)
                .replace(Regex("لتر\\s*ج\\s*\\.?\\s*م?"), "لتر")
                .replace(Regex("مل\\s*ج\\s*\\.?\\s*م?"), "مل")
                .replace(Regex("\\s*ج\\s*\\.?\\s*م\\s*$"), "")
                .replace(Regex("\\s+ج\\s*$"), "")
                .replace(Regex("[|\\\\/_]+"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
            if (s.endsWith("-")) s = s.dropLast(1).trim()
            return s
        }

        fun extractSizeNumber(text: String): String {
            val ascii = toAsciiDigits(text)
            val m = Regex("(1\\.5|550|600|400|360|350|300|250|200|\\b[12]\\b)").find(ascii)
            if (m != null) return m.groupValues[1]
            val fallback = Regex("(\\d+(?:\\.\\d+)?)").find(ascii)
            return fallback?.groupValues?.get(1) ?: ""
        }

        fun textSimilarity(aRaw: String, bRaw: String): Double {
            val a = normalizeArabic(aRaw)
            val b = normalizeArabic(bRaw)
            if (a == b && a.isNotBlank()) return 1.0
            if (a.isBlank() || b.isBlank()) return 0.0
            val lev = 1.0 - (levenshtein(a, b).toDouble() / max(1, max(a.length, b.length)))
            val tokA = a.split(" ").filter { it.length >= 2 }.toSet()
            val tokB = b.split(" ").filter { it.length >= 2 }.toSet()
            val jaccard = if (tokA.isEmpty() || tokB.isEmpty()) 0.0
            else tokA.intersect(tokB).size.toDouble() / tokA.union(tokB).size.toDouble()
            return lev * 0.55 + jaccard * 0.45
        }

        private fun stripFillers(norm: String): String =
            norm.split(" ").filter { it.isNotBlank() && it !in FILLER_WORDS }.joinToString(" ")

        private fun detectBrand(norm: String): String {
            val tokens = norm.split(" ").filter { it.length >= 2 }
            for ((brand, variants) in BRAND_PATTERNS) {
                for (tok in tokens) {
                    if (variants.any { tok == it || (it.length >= 4 && tok.startsWith(it.take(4))) }) return brand
                }
            }
            val firstWords = tokens.take(2)
            var bestBrand = ""
            var bestSim = 0.0
            for (w in firstWords) {
                if (w.length < 3) continue
                for ((brand, variants) in BRAND_PATTERNS) {
                    for (v in variants) {
                        val sim = 1.0 - (levenshtein(w, v).toDouble() / max(w.length, v.length))
                        if (sim > bestSim && sim >= 0.72) { bestSim = sim; bestBrand = brand }
                    }
                }
            }
            return bestBrand
        }

        private fun detectFlavors(norm: String): Set<String> {
            val found = mutableSetOf<String>()
            val tokens = norm.split(" ").filter { it.length >= 2 }
            for ((flavor, variants) in FLAVOR_PATTERNS) {
                for (tok in tokens) {
                    if (variants.any { tok == it || tok.contains(it) || (it.length >= 4 && levenshtein(tok, it) <= 1) }) {
                        found.add(flavor)
                        break
                    }
                }
            }
            return found
        }

        private fun levenshtein(s1: String, s2: String): Int {
            val m = s1.length
            val n = s2.length
            val dp = IntArray(n + 1) { it }
            for (i in 1..m) {
                var prev = dp[0]
                dp[0] = i
                for (j in 1..n) {
                    val temp = dp[j]
                    val cost = if (s1[i - 1] == s2[j - 1]) 0 else 1
                    dp[j] = min(min(dp[j] + 1, dp[j - 1] + 1), prev + cost)
                    prev = temp
                }
            }
            return dp[n]
        }
    }

    fun matchProduct(
        rawArabic: String,
        latinHint: String,
        piecesPerUnit: Int = 0,
        unitPrice: Double = 0.0
    ): ProductMatchResult {
        val cleaned = cleanDisplayProductName(rawArabic)
        val normInput = normalizeArabic(cleaned)
        val catalog = db.getAllCatalogProducts()

        if (catalog.isEmpty()) {
            return ProductMatchResult(cleaned.ifBlank { "صنف غير معروف" }, false, 0.0, emptyList(), 0.0, 0)
        }

        // Repair common Kartona OCR `9` -> `6` pieces-per-unit misread
        val effectivePieces = if (piecesPerUnit == 9) 6 else piecesPerUnit

        // 0. Check curated + learned OCR Alias table (exact first, then fuzzy >= 0.82!)
        val aliasKey = normalizeForAlias(cleaned)
        val inputSizePre = extractSizeNumber(latinHint).ifBlank { extractSizeNumber(cleaned) }
        if (isSafeAliasKey(aliasKey)) {
            val directAlias = db.resolveAlias(aliasKey) ?: db.resolveAliasFuzzy(aliasKey, inputSizePre)
            val catObj = catalog.firstOrNull { it.name == directAlias }
            if (directAlias != null && catObj != null) {
                val others = catalog.map { it.name }.filter { it != directAlias }.take(2)
                return ProductMatchResult(directAlias, true, 1.0, listOf(directAlias) + others, catObj.avgPrice, catObj.piecesPerUnit)
            }
        }

        val inputSize = extractSizeNumber(latinHint).ifBlank { extractSizeNumber(cleaned) }
        val inputBrand = detectBrand(normInput)
        val inputFlavors = detectFlavors(normInput)
        val coreInput = stripFillers(normInput)

        val scored = catalog.map { cand ->
            val normCand = normalizeArabic(cand.name)
            val candSize = extractSizeNumber(cand.name)
            val candBrand = detectBrand(normCand)
            val candFlavors = detectFlavors(normCand)
            val coreCand = stripFillers(normCand)

            var score = combinedSimilarity(coreInput.ifBlank { normInput }, coreCand.ifBlank { normCand }) * 0.48
            if (inputBrand.isNotBlank() && candBrand.isNotBlank()) {
                score += if (inputBrand == candBrand) 0.24 else -0.35
            }
            if (inputFlavors.isNotEmpty() || candFlavors.isNotEmpty()) {
                val inter = inputFlavors.intersect(candFlavors).size
                val union = inputFlavors.union(candFlavors).size
                if (union > 0) {
                    val fJaccard = inter.toDouble() / union.toDouble()
                    score += (fJaccard * 0.30) - ((1.0 - fJaccard) * 0.16)
                }
            }
            if (inputSize.isNotBlank() && candSize.isNotBlank()) {
                score += if (inputSize == candSize) 0.18 else -0.42
            }
            if (effectivePieces > 0 && cand.piecesPerUnit > 0) {
                score += if (effectivePieces == cand.piecesPerUnit) 0.16 else -0.32
            }
            if (unitPrice > 0.0 && cand.avgPrice > 0.0) {
                val pctDiff = abs(unitPrice - cand.avgPrice) / cand.avgPrice
                score += when {
                    pctDiff <= 0.16 -> 0.14
                    pctDiff <= 0.28 -> 0.04
                    pctDiff >= 0.40 -> -0.22
                    else -> -0.06
                }
            }
            Pair(cand, score)
        }.sortedByDescending { it.second }

        val top3 = scored.take(3).map { it.first.name }
        val best = scored.first()
        val secondScore = scored.getOrNull(1)?.second ?: 0.0
        val margin = best.second - secondScore

        val isConfident = best.second >= 0.68 || (best.second >= 0.56 && margin >= 0.18)
        val normConf = best.second.coerceIn(0.0, 1.0)

        return if (isConfident) {
            ProductMatchResult(best.first.name, true, normConf, top3, best.first.avgPrice, best.first.piecesPerUnit)
        } else {
            ProductMatchResult(cleaned.ifBlank { best.first.name }, false, normConf, top3, best.first.avgPrice, best.first.piecesPerUnit)
        }
    }

    private fun combinedSimilarity(a: String, b: String): Double {
        if (a == b) return 1.0
        if (a.isBlank() || b.isBlank()) return 0.0
        val lev = 1.0 - (levenshtein(a, b).toDouble() / max(1, max(a.length, b.length)))
        val tokA = a.split(" ").filter { it.length >= 2 }.toSet()
        val tokB = b.split(" ").filter { it.length >= 2 }.toSet()
        val jaccard = if (tokA.isEmpty() || tokB.isEmpty()) 0.0
        else tokA.intersect(tokB).size.toDouble() / tokA.union(tokB).size.toDouble()
        return lev * 0.55 + jaccard * 0.45
    }
}
