# Face Studio Android

بيئة تطوير متكاملة لإنشاء وتصميم واجهات ساعات Huawei الذكية مباشرة من الهاتف (**Mobile-First Watchface IDE**).

**الجهاز المستهدف أولاً:** Huawei Watch Fit 5 Pro (`HWHD13`, `408 × 480`, LTPO AMOLED, HarmonyOS 6.1).

## حالة المشروع
- **المرحلة 0 (التأسيس والتخطيط):** مكتملة وموثقة.
- **المرحلة 1 (الأساس التقني لملفات HWT):** مكتملة برمجيًا واختباريًا على فرع `stage-1/hwt-foundation`.
- **المرحلة 2 (النواة المعمارية ومحرك المشروع):** منفّذة ومُتحقق منها آليًا على فرع `stage-2/core-architecture` — بانتظار اعتماد المستخدم قبل الإغلاق الرسمي والانتقال للمرحلة 3. انظر [تقرير التسليم](docs/reports/stage-2-delivery-report.md) و[وثيقة المعمارية](docs/architecture/stage-2-core-architecture.md).
- **المراحل 3–13:** لم تبدأ بعد.
- **المرحلة 14 (استيراد وتحليل HWT — Scope B):** مؤجلة.

انظر [سجل حالة المشروع](docs/project-status.md) و[خارطة الطريق الرسمية](docs/roadmap/Face_Studio_Android_Project_Roadmap.md).

## هيكل المستودع
```text
FaceStudioAndroid/
├── app/                          # تطبيق Android (Compose) — شاشة حالة فقط حتى الآن
├── core/
│   ├── model/                    # نماذج المشروع والطبقات والأصول (.fsproj schema v1)
│   ├── storage/                  # تخزين .fsproj الآمن + التحقق + ترقية المخطط
│   ├── rendering/                # RenderScene بترتيب Bottom-to-Top + LayerOrder
│   └── editor-engine/            # EditorStateHolder + Undo/Redo (مستقل عن الواجهة)
├── docs/
│   ├── roadmap/                  # خارطة الطريق الرسمية
│   ├── hwt-spec/                 # مواصفات HWT Binary v2 (المرحلة 1)
│   ├── architecture/             # وثيقة معمارية المرحلة 2
│   ├── reports/                  # تقرير تسليم المرحلة 2
│   └── project-status.md         # سجل حالة المشروع
└── tools/hwt-analyzer/           # أدوات تحليل/بناء/تحقق HWT (المرحلة 1)
```

## بناء التطبيق وتشغيل الاختبارات (المرحلة 2)
يتطلب JDK 21 وAndroid SDK 35. اضبط `ANDROID_SDK_ROOT` أو أنشئ `local.properties` محليًا (`sdk.dir=...`، وهو مستثنى من Git).

```bash
# اختبارات وحدات النواة (20 اختبارًا)
./gradlew :core:model:test :core:storage:test :core:rendering:test :core:editor-engine:test

# تجميع APK تجريبي
./gradlew :app:assembleDebug
# الناتج: app/build/outputs/apk/debug/app-debug.apk
```

> ملاحظة: التحقق الحالي آلي (JVM) + تجميع APK؛ لم يُشغَّل التطبيق على جهاز حقيقي بعد.

## أدوات المرحلة 1
```bash
cd tools/hwt-analyzer

# تحليل ملف .hwt
python3 hwt_analyzer.py path/to/watchface.hwt --dump-pb

# إنشاء حزمة POC أولية
python3 hwt_poc_builder.py out/face_studio_poc.hwt --title "FaceStudioPOC"

# التحقق الهيكلي (ملاحظة: PASS الهيكلي لا يعني صلاحية التثبيت على الساعة)
python3 hwt_verifier.py out/face_studio_poc.hwt

# تشغيل الاختبارات الآلية (الاختبارات المرتبطة بالعينات المحلية تُتخطى عند غيابها)
python3 -m unittest discover -s . -p "test_*.py" -v
```

> **ملاحظة:** لا تُرفع عينات `.hwt` الخارجية المرجعية إلى المستودع.
