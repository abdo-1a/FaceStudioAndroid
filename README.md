# Face Studio Android

بيئة تطوير متكاملة لإنشاء وتصميم واجهات ساعات Huawei الذكية مباشرة من الهاتف (**Mobile-First Watchface IDE**).

**الجهاز المستهدف أولاً:** Huawei Watch Fit 5 Pro (`HWHD13`, `408 × 480`, LTPO AMOLED, HarmonyOS 6.1).

## حالة المشروع
- **المرحلة 0 (التأسيس والتخطيط):** مكتملة وموثقة.
- **المرحلة 1 (الأساس التقني لملفات HWT):** مكتملة برمجياً واختبارياً — بانتظار المراجعة والإغلاق الرسمي قبل الانتقال للمرحلة 2.
- **المراحل 2–13:** لم تبدأ بعد.
- **المرحلة 14 (استيراد وتحليل HWT — Scope B):** مؤجلة.

انظر [سجل حالة المشروع](docs/project-status.md) و[خارطة الطريق الرسمية](docs/roadmap/Face_Studio_Android_Project_Roadmap.md).

## هيكل المستودع الحالي
```text
FaceStudioAndroid/
├── docs/
│   ├── roadmap/
│   │   └── Face_Studio_Android_Project_Roadmap.md
│   ├── hwt-spec/
│   │   └── HWHD13_HWT_v2_Spec.md
│   └── project-status.md
└── tools/
    └── hwt-analyzer/
        ├── hwt_analyzer.py
        ├── hwt_poc_builder.py
        ├── hwt_verifier.py
        └── test_hwt_foundation.py
```

## تشغيل أدوات المرحلة 1 والاختبارات
```bash
cd tools/hwt-analyzer

# تحليل ملف .hwt
python3 hwt_analyzer.py path/to/watchface.hwt --dump-pb

# إنشاء حزمة POC أولية
python3 hwt_poc_builder.py out/face_studio_poc.hwt --title "FaceStudioPOC"

# التحقق الهيكلي (ملاحظة: PASS الهيكلي لا يعني صلاحية التثبيت على الساعة)
python3 hwt_verifier.py out/face_studio_poc.hwt

# تشغيل الاختبارات الآلية
python3 -m unittest discover -s . -p "test_*.py" -v
```

> **ملاحظة:** لا تُرفع عينات `.hwt` الخارجية المرجعية إلى المستودع؛ الاختبارات المرتبطة بعينات محلية تعمل عند وجودها في المسار المرجعي أو يمكن تحويلها إلى اختبارات اختيارية (`skipUnless`) في بيئات CI.
