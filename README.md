# Face Studio Android

بيئة تطوير متكاملة لإنشاء وتصميم واجهات ساعات Huawei الذكية مباشرة من الهاتف (**Mobile-First Watchface IDE**).

**الجهاز المستهدف أولًا:** Huawei Watch Fit 5 Pro. تعرض Huawei دقة `480×408` لشاشة AMOLED مقاس 1.92 بوصة وكثافة 328 PPI. عيّنتا HWT توثقان مساحة رسم الواجهة `408×480`، ويحفظ المشروع القيمتين مع مصدر كل منهما.

## حالة المشروع
- **المرحلة 0:** مكتملة وموثقة.
- **المرحلة 1:** مكتملة وموثقة على `stage-1/hwt-foundation`؛ فحص التثبيت العملي للعينات أفاد به المستخدم، وتوافق التثبيت العام لحزم HWT المولدة ما زال خارج إثبات هذه المرحلة.
- **المرحلة 2:** مكتملة ومُعتمدة للانتقال بتوجيه المستخدم على `stage-2/core-architecture`.
- **المرحلة 3 (Device Profiles & Capabilities):** قيد التنفيذ على `stage-3/device-profiles`.
- **المرحلة 14:** استيراد وتحليل HWT مؤجل.

انظر [سجل حالة المشروع](docs/project-status.md) و[خارطة الطريق الرسمية](docs/roadmap/Face_Studio_Android_Project_Roadmap.md).

## هيكل المستودع
```text
FaceStudioAndroid/
├── app/                          # تطبيق Android/Compose
├── core/
│   ├── model/                    # نماذج المشروع والطبقات والأصول (.fsproj schema v1)
│   ├── storage/                  # تخزين .fsproj والتحقق وترقية المخطط
│   ├── rendering/                # RenderScene وترتيب الطبقات
│   ├── editor-engine/             # EditorStateHolder وUndo/Redo
│   └── device-profile/            # DeviceProfile وDeviceCapabilities وكتالوج الأجهزة
├── docs/
│   ├── roadmap/                  # خارطة الطريق
│   ├── hwt-spec/                 # مواصفات HWT المرصودة في العينات
│   ├── architecture/             # وثائق المعمارية
│   ├── reports/                  # تقارير تسليم المراحل
│   └── project-status.md
└── tools/hwt-analyzer/           # تحليل وبناء والتحقق من HWT
```

## البناء والاختبارات
يتطلب JDK 21 وAndroid SDK 35. اضبط `ANDROID_SDK_ROOT` أو أنشئ `local.properties` محليًا (`sdk.dir=...`، وهو مستثنى من Git).

```bash
./gradlew :core:model:test :core:storage:test :core:rendering:test :core:editor-engine:test :core:device-profile:test
./gradlew :app:assembleDebug
```

## مرجع مواصفات الساعة
- [مواصفات Huawei Watch Fit 5 Pro الرسمية](https://consumer.huawei.com/en/wearables/watch-fit5-pro/specs/)
- [صفحة المنتج ومعدل تحديث LTPO](https://consumer.huawei.com/en/wearables/watch-fit5-pro/)
- مواصفات HWT المستخرجة من العينات: [HWHD13_HWT_v2_Spec.md](docs/hwt-spec/HWHD13_HWT_v2_Spec.md)

معلومات كثافة Android والمناطق الآمنة وقيود HWT للطبقات والحجم والخطوط وحد OPR تبقى `UNKNOWN` حتى يثبتها مصدر موثوق أو اختبار موثق.
