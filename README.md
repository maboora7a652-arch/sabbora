<div dir="rtl">

# سبورة

حوّل تابلت أندرويد قديم وقلم عادي لجرافيك تابلت للشرح والمذاكرة. اللي بتكتبه على التابلت بيظهر على اللابتوب لحظة بلحظة، وبيتحفظ في كشاكيل.

**[نزّل سبورة لويندوز](https://github.com/maboora7a652-arch/sabbora/releases/latest/download/Sabbora.msi)** · [كل النسخ](https://github.com/maboora7a652-arch/sabbora/releases)

![برنامج اللابتوب](docs/pictures/laptop.png)

## بيعمل إيه

- **خط أنضف:** بيوصّل التقطيع لما شاشة التابلت تضيّع القلم، وبينعّم الرعشة.
- **سند الإيد:** تسند إيدك على الشاشة والقلم يكتب جنبها.
- **سطر مكبّر:** تكتب كبير تحت، والكلام ينزل صغير في مكانه.
- **أدوات:** هايلايتر، ليزر، 25 شكل هندسي، جراف، جدول، تحديد ونقل، وتراجع بلمسة صباعين.
- **صور وPDF:** تفتحهم وتكتب عليهم من الجهازين، وتلزق صورة أو كلام بـCtrl+V.
- **آلة حاسبة علمية**، و«**احسبها**»: تحدد مسألة كتبتها بإيدك، فيقراها ويحلها ويكتب الناتج جنبها.
- **تصدير PDF** للصفحات اللي تختارها.

![تطبيق التابلت](docs/pictures/tablet.png)

<img src="docs/pictures/calculator.png" width="240" alt="الآلة الحاسبة">

## التثبيت

**محتاج:** لابتوب ويندوز 10 أو 11 (64 بت)، تابلت أندرويد 6 أو أحدث، وكابل USB.

1. نزّل [Sabbora.msi](https://github.com/maboora7a652-arch/sabbora/releases/latest/download/Sabbora.msi) (حوالي 200 ميجا) وافتحه. لو ويندوز قال «Windows protected your PC»، دوس **More info** وبعدها **Run anyway**. الرسالة دي بتظهر لأن البرنامج مش متوقّع بشهادة مدفوعة.
2. على التابلت افتح الإعدادات، وبعدها «حول الجهاز»، ودوس على **رقم الإصدار** 7 مرات. هتظهر لك «خيارات المطوّر»، شغّل منها **تصحيح USB**.
3. وصّل الكابل، ودوس **السماح** على التابلت.
4. في برنامج اللابتوب دوس **تثبيت التطبيق على التابلت**، وبعدها افتح «سبورة» عليه.

لو البرنامج مش شايف التابلت، ثبّت تعريف USB بتاع شركته ([سامسونج](https://developer.samsung.com/android-usb-driver)).

**من غير كابل:** نزّل [Sabbora.apk](https://github.com/maboora7a652-arch/sabbora/releases/latest/download/Sabbora.apk) على التابلت، ودوس «اتصال بالواي فاي» في برنامج اللابتوب، واكتب العنوان والكود اللي هيظهروا. الاتصال ده مش مشفّر، فاستخدمه على شبكة بيتك بس.

## التحديثات

لما تنزل نسخة جديدة هتلاقي «فيه نسخة جديدة» في برنامج اللابتوب. دوس **حدّث دلوقتي**، وهو هينزّلها ويثبّتها ويفتح تاني. بعدها وصّل التابلت بالكابل ودوس **حدّث التابلت**. كشاكيلك بتفضل زي ما هي.

## قبل ما تستخدمه

- اتجرب على تابلت واحد بس: **Samsung SM-T585**. المفروض يشتغل على غيره، لكن سند الإيد ممكن يحتاج ظبط. لو قابلتك مشكلة، [اكتبها هنا](https://github.com/maboora7a652-arch/sabbora/issues) ومعاها موديل التابلت.
- «احسبها» بتغلط ساعات في قراية رقم أو حرف. راجع المسألة على شاشة الحاسبة قبل ما تاخد الناتج.
- الحاسبة على اللابتوب محتاجة Chrome أو Edge.

## خصوصيتك

كتابتك وصورك بتفضل على أجهزتك، في `Documents\Sabbora`. البرنامج بيستخدم النت في تلات حاجات بس:

- يسأل صفحة المشروع على GitHub فيه نسخة جديدة ولا لأ.
- ينزّل ملفات قراية المسائل مرة واحدة لو طلبتها (318 ميجا). القراية نفسها على اللابتوب.
- ينزّل ملف اللغة من Google لو شغّلت مود القلم الضعيف، وهو مقفول من الأول. مكتبة Google ممكن تبعت لهم إحصائيات استخدام.

</div>

---

## In English

Sabbora turns an old Android tablet and any stylus into a writing tablet for a Windows laptop. Ink shows on the laptop as it is written and is kept in notebooks. It repairs strokes that a failing panel breaks, lets a hand rest on the glass, and reads and solves handwritten problems. The interface is in Egyptian Arabic. It has been tried on one tablet, a Samsung SM-T585.

### Building

Android Studio (for its Java and the Android SDK) is all that is needed. In PowerShell, from this folder:

```powershell
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
.\gradlew :core:test :desktop:test :tablet:testDebugUnitTest
.\gradlew :tablet:assembleRelease
.\gradlew :desktop:run
```

| Folder | What is in it |
|---|---|
| `core/` | shared Kotlin: ink, pages, the link |
| `desktop/` | the laptop app (Compose Desktop) |
| `tablet/` | the Android app |
| `calculator/` | the calculator, a page that both apps show ([more](calculator/README.md)) |
| `models/math/` | the reader of handwritten problems ([more](models/math/README.md)) |

The installer needs a full JDK 25 with its `jmods`: `.\gradlew :desktop:packageMsi`. An app that you build yourself has your own key, so Android will not install it over a published one.

`release.ps1` publishes a new version.

## Licence

[MIT](LICENSE). It contains the work of others: [THIRD-PARTY.md](THIRD-PARTY.md).
