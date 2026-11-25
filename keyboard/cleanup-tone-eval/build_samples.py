"""Write samples.jsonl: synthetic raw dictations and the tidy text that keeps the speaker's tone.

All samples are written by hand for this eval (WP V1, 24 Nov 2026). None comes from a real Mirza user.
Raw text imitates on-device ASR output: no half-spaces, almost no punctuation, some broken words
(a dropped sound, as in «حامگی» for «حاملگی»), few fillers, some spoken self-corrections.

In this source file "_" stands for the half-space (ZWNJ, U+200C); it is replaced when the JSONL is written.

Fields:
  id, speaker, register      who talks and how
  raw                        what the speech engine wrote
  expected                   the tidy text: same words, same register; only errors fixed
  fixes                      [broken, intended] word fixes the cleanup must make
  keep                       spoken (or formal) forms that must stay exactly as they are
  selfcorr                   {"drop": ..., "keep": ...} for a spoken self-correction
  must_keep                  names, numbers and English that must survive
  optional_drop              raw words that may be dropped or kept (false starts, fillers)
  equiv                      [variant, canonical] spellings that count as the same word
  question                   true when the text is a question
"""

import json
from pathlib import Path

Z = "‌"

S = [
    dict(id="S01", speaker="teen boy to friend", register="slang",
         raw="داداش امشب میای بریم بیرون یا باز میخوای بشینی پای گیم دیگه حوصلم سر رفت",
         expected="داداش، امشب میای بریم بیرون یا باز می_خوای بشینی پای گیم؟ دیگه حوصلم سر رفت.",
         keep=["میای", "می_خوای", "دیگه", "حوصلم"], question=True),
    dict(id="S02", speaker="teen girl to friend", register="slang",
         raw="وای نگار نمیدونی چی شد امروز سر کلاس استاده یهو گیر داد بهم که چرا گوشیت دستته منم کپ کردم",
         expected="وای نگار، نمی_دونی چی شد! امروز سر کلاس استاده یهو گیر داد بهم که چرا گوشیت دستته. منم کپ کردم.",
         keep=["نمی_دونی", "استاده", "یهو", "بهم", "دستته", "منم", "کپ"], must_keep=["نگار"]),
    dict(id="S03", speaker="teen to classmate", register="colloquial",
         raw="فردا امتان ریاضی داریم من هیچی نخوندم یه جزوه داری برام بفرستی",
         expected="فردا امتحان ریاضی داریم، من هیچی نخوندم. یه جزوه داری برام بفرستی؟",
         fixes=[["امتان", "امتحان"]], keep=["هیچی", "نخوندم", "یه", "بفرستی"], question=True),
    dict(id="S04", speaker="mother to son", register="family colloquial",
         raw="مامان جان شام گذاشتم تو یخچال گرمش کن بخور منم ساعت نه میام خونه کلید یادت نره",
         expected="مامان جان، شام گذاشتم تو یخچال، گرمش کن بخور. منم ساعت نه میام خونه. کلید یادت نره.",
         keep=["تو", "گرمش", "منم", "میام", "خونه", "نره"], must_keep=["نه"]),
    dict(id="S05", speaker="daughter to father", register="family colloquial",
         raw="بابا ما ساعت چهار نه ببخشید سه میرسیم فرودگاه بیا دنبالمون",
         expected="بابا، ما ساعت سه می_رسیم فرودگاه، بیا دنبالمون.",
         keep=["می_رسیم", "دنبالمون"], selfcorr={"drop": "ساعت چهار", "keep": "ساعت سه"}),
    dict(id="S06", speaker="niece to aunt", register="family colloquial",
         raw="خاله جان دکتر گفت دوران حامگی باید آهن بخوره نگران نباشید حالش خوبه",
         expected="خاله جان، دکتر گفت دوران حاملگی باید آهن بخوره. نگران نباشید، حالش خوبه.",
         fixes=[["حامگی", "حاملگی"]], keep=["بخوره", "خوبه"]),
    dict(id="S07", speaker="older official, board notice", register="formal",
         raw="با سلام و احترام به استحضار میرساند جلسه هیئت مدیره روز شنبه ساعت ده صبح در محل دفتر مرکزی برگزار خواهد شد خواهشمند است حضور بهم رسانید",
         expected="با سلام و احترام، به استحضار می_رساند جلسه هیئت مدیره روز شنبه ساعت ده صبح در محل دفتر مرکزی برگزار خواهد شد. خواهشمند است حضور بهم رسانید.",
         keep=["می_رساند", "خواهد", "خواهشمند", "است", "رسانید"], must_keep=["شنبه", "ده"],
         equiv=[["هیئتمدیره", "هیئت مدیره"], ["هیات", "هیئت"], ["بههم", "بهم"]]),
    dict(id="S08", speaker="older official, letter", register="formal",
         raw="جناب آقای دکتر رضایی مدارک درخواستی پیوس همین نامه ارسال میگردد لطفاً پس از برسی نتیجه را اعلام فرمایید",
         expected="جناب آقای دکتر رضایی، مدارک درخواستی پیوست همین نامه ارسال می_گردد. لطفاً پس از بررسی، نتیجه را اعلام فرمایید.",
         fixes=[["پیوس", "پیوست"], ["برسی", "بررسی"]], keep=["می_گردد", "را", "فرمایید"], must_keep=["رضایی"]),
    dict(id="S09", speaker="grandmother to grandchild", register="older colloquial",
         raw="عزیزم دیروز رفتم بیمارسان آزمایش دادم دکتر گفت قندت یه کم بالاست ولی جای نگرانی نیست",
         expected="عزیزم، دیروز رفتم بیمارستان آزمایش دادم. دکتر گفت قندت یه کم بالاست، ولی جای نگرانی نیست.",
         fixes=[["بیمارسان", "بیمارستان"]], keep=["یه", "بالاست", "قندت"]),
    dict(id="S10", speaker="freelancer to client", register="polite colloquial",
         raw="سلام آقای کریمی فاکتور رو فرستادم براتون اگه مشکلی نداره تا آخر هفته پرداخ کنید ممنون میشم",
         expected="سلام آقای کریمی، فاکتور رو فرستادم براتون. اگه مشکلی نداره، تا آخر هفته پرداخت کنید ممنون می_شم.",
         fixes=[["پرداخ", "پرداخت"]], keep=["رو", "براتون", "اگه", "نداره", "می_شم"], must_keep=["کریمی"]),
    dict(id="S11", speaker="sales officer, formal email", register="formal",
         raw="احتراماً پیرو مذاکرات تلفنی پیش فاکتور شماره دویست و سی و پنج به پیوست ارسال میشود خواهشمند است نسبت به تایید آن اقدام فرمایید",
         expected="احتراماً، پیرو مذاکرات تلفنی، پیش_فاکتور شماره دویست و سی و پنج به پیوست ارسال می_شود. خواهشمند است نسبت به تأیید آن اقدام فرمایید.",
         keep=["می_شود", "فرمایید", "آن"], must_keep=["دویست", "سی", "پنج"],
         equiv=[["پیشفاکتور", "پیش فاکتور"]]),
    dict(id="S12", speaker="contractor to customer", register="business colloquial",
         raw="قیمت نهایی میشه پنجاه میلیون نه ببخشید پنجاه و پنج میلیون با نصب",
         expected="قیمت نهایی می_شه پنجاه و پنج میلیون، با نصب.",
         keep=["می_شه"], selfcorr={"drop": "میشه پنجاه میلیون", "keep": "پنجاه و پنج میلیون"}),
    dict(id="S13", speaker="developer to team", register="mixed Persian-English",
         raw="امروز نسخه جدید رو دیپلوی کردیم ولی یه باگ تو لاگین هست که ریکوئستا خطا میدن",
         expected="امروز نسخه جدید رو دیپلوی کردیم، ولی یه باگ تو لاگین هست که ریکوئستا خطا می_دن.",
         keep=["رو", "یه", "تو", "می_دن", "ریکوئستا"],
         equiv=[["deploy", "دیپلوی"], ["bug", "باگ"], ["login", "لاگین"]]),
    dict(id="S14", speaker="manager to assistant", register="mixed Persian-English",
         raw="جلسه فردا رو کنسل کن و یه ایمیل به تیم بزن که ددلاین پروژه افتاد هفته بعد",
         expected="جلسه فردا رو کنسل کن و یه ایمیل به تیم بزن که ددلاین پروژه افتاد هفته بعد.",
         keep=["رو", "یه", "بزن", "افتاد"],
         equiv=[["cancel", "کنسل"], ["email", "ایمیل"], ["deadline", "ددلاین"]]),
    dict(id="S15", speaker="young woman to friend", register="mixed Persian-English",
         raw="بهش گفتم that's not my problem بعد قطع کرد اصلا باورم نمیشه",
         expected="بهش گفتم: «that's not my problem». بعد قطع کرد. اصلاً باورم نمی_شه!",
         keep=["بهش", "نمی_شه", "باورم"], must_keep=["that's", "not", "my", "problem"]),
    dict(id="S16", speaker="teen to friend", register="slang",
         raw="اِم ببین من امشب نمیتونم بیام چون مامانم گیر داده ولی فردا حتما هستم",
         expected="ببین، من امشب نمی_تونم بیام، چون مامانم گیر داده. ولی فردا حتماً هستم.",
         keep=["ببین", "نمی_تونم", "مامانم", "داده"], optional_drop=["ام"]),
    dict(id="S17", speaker="school leaver to cousin", register="colloquial",
         raw="راستش خیلی سرگم شدم نمیدونم کدوم رشته رو انتخاب کنم تو نظرت چیه",
         expected="راستش خیلی سردرگم شدم. نمی_دونم کدوم رشته رو انتخاب کنم. تو نظرت چیه؟",
         fixes=[["سرگم", "سردرگم"]], keep=["نمی_دونم", "کدوم", "رو", "چیه"], question=True),
    dict(id="S18", speaker="student to parent", register="colloquial",
         raw="امروز رفتم دانگاه ثبت نام کنم گفتن مدارکت ناقصه باید فردا دوباره بیای",
         expected="امروز رفتم دانشگاه ثبت_نام کنم، گفتن مدارکت ناقصه، باید فردا دوباره بیای.",
         fixes=[["دانگاه", "دانشگاه"]], keep=["گفتن", "ناقصه", "بیای"], equiv=[["ثبتنام", "ثبت نام"]]),
    dict(id="S19", speaker="father to child", register="family colloquial",
         raw="به علی بگو نه به رضا بگو کلید انباری دست منه",
         expected="به رضا بگو کلید انباری دست منه.",
         keep=["منه"], must_keep=["رضا"], selfcorr={"drop": "به علی بگو", "keep": "به رضا بگو"}),
    dict(id="S20", speaker="colleague in group chat", register="colloquial",
         raw="جلسه رو بذاریم دوشنبه نه نه سه شنبه بهتره",
         expected="جلسه رو بذاریم سه_شنبه، بهتره.",
         keep=["رو", "بذاریم", "بهتره"], selfcorr={"drop": "دوشنبه", "keep": "سه شنبه"},
         equiv=[["سهشنبه", "سه شنبه"]]),
    dict(id="S21", speaker="employee to manager", register="polite colloquial",
         raw="من من فکر میکنم که این طرح طرح خوبیه ولی هزینش زیاده",
         expected="من فکر می_کنم که این طرح خوبیه، ولی هزینش زیاده.",
         keep=["خوبیه", "هزینش", "زیاده"]),
    dict(id="S22", speaker="shop owner to employee", register="business colloquial",
         raw="علی جان اون گزارش فروش ماه پیش رو تا ظهر برام بفرست میخوام برا جلسه آماده کنم",
         expected="علی جان، اون گزارش فروش ماه پیش رو تا ظهر برام بفرست، می_خوام برا جلسه آماده کنم.",
         keep=["اون", "رو", "می_خوام", "برا"], must_keep=["علی"]),
    dict(id="S23", speaker="customer to online shop", register="polite colloquial",
         raw="سلام وقت بخیر سفارش من سه روزه رسیده ولی کارتنش پاره بود و یکی از لیوانا شکسته چیکار باید بکنم",
         expected="سلام، وقت بخیر. سفارش من سه روزه رسیده، ولی کارتنش پاره بود و یکی از لیوانا شکسته. چیکار باید بکنم؟",
         keep=["روزه", "لیوانا", "چیکار", "کارتنش"], must_keep=["سه"], question=True,
         equiv=[["به خیر", "بخیر"], ["چه کار", "چیکار"]]),
    dict(id="S24", speaker="older man, greeting", register="formal",
         raw="انشالله که حال همگی خوب باشد خداوند به شما سلامتی عطا فرماید",
         expected="انشالله که حال همگی خوب باشد. خداوند به شما سلامتی عطا فرماید.",
         keep=["باشد", "فرماید"],
         equiv=[["انشاءالله", "انشالله"], ["انشاالله", "انشالله"], ["ان شاءالله", "انشالله"], ["ان شاالله", "انشالله"]]),
    dict(id="S25", speaker="note to self", register="colloquial",
         raw="یادم باشه فردا قبض برق رو بدم و به آرایشگاه زنگ بزنم برای پنجشنبه وقت بگیرم",
         expected="یادم باشه فردا قبض برق رو بدم و به آرایشگاه زنگ بزنم، برای پنجشنبه وقت بگیرم.",
         keep=["باشه", "رو"], equiv=[["پنج شنبه", "پنجشنبه"]]),
    dict(id="S26", speaker="pharmacist voice note", register="colloquial",
         raw="این دارو رو فقط بعد غذا اسفاده کن وگرنه معدت درد میگیره",
         expected="این دارو رو فقط بعد غذا استفاده کن، وگرنه معدت درد می_گیره.",
         fixes=[["اسفاده", "استفاده"]], keep=["رو", "معدت", "می_گیره"]),
    dict(id="S27", speaker="woman to sister", register="family colloquial",
         raw="آخر هفته قراره برن خاسگاری دخترخالم همه خیلی هیجان دارن",
         expected="آخر هفته قراره برن خواستگاری دخترخالم، همه خیلی هیجان دارن.",
         fixes=[["خاسگاری", "خواستگاری"]], keep=["قراره", "برن", "دخترخالم", "دارن"],
         equiv=[["دختر خالم", "دخترخالم"]]),
    dict(id="S28", speaker="office worker to colleague", register="mixed Persian-English",
         raw="فایل رو تو گوگل درایو آپلود کردم لینکشو برات واتساپ میکنم",
         expected="فایل رو تو گوگل درایو آپلود کردم، لینکشو برات واتساپ می_کنم.",
         keep=["رو", "لینکشو", "برات", "می_کنم"],
         equiv=[["google", "گوگل"], ["drive", "درایو"], ["upload", "آپلود"], ["whatsapp", "واتساپ"], ["واتس اپ", "واتساپ"]]),
    dict(id="S29", speaker="young man to partner", register="colloquial",
         raw="ببین من یعنی منظورم این نبود که تو مقصری فقط گفتم یه کم دیرتر جواب دادی همین",
         expected="ببین، من یعنی منظورم این نبود که تو مقصری؛ فقط گفتم یه کم دیرتر جواب دادی، همین.",
         keep=["مقصری", "یه", "همین"], optional_drop=["من", "یعنی"]),
    dict(id="S30", speaker="teen to friend", register="slang",
         raw="اوه مای گاد این آهنگه رو شنیدی خیلی خفنه بفرس برا بقیه بچه ها",
         expected="اوه مای گاد، این آهنگه رو شنیدی؟ خیلی خفنه! بفرس برا بقیه بچه_ها.",
         keep=["آهنگه", "خفنه", "بفرس", "برا", "رو"], question=True,
         equiv=[["oh", "اوه"], ["my", "مای"], ["god", "گاد"]]),
    dict(id="S31", speaker="older man, condolence", register="formal",
         raw="درگذشت پدر بزرگوارتان را صمیمانه تسلیت عرض میکنم و برای ایشان علو درجات و برای شما صبر جزیل از خداوند منان مسئلت دارم",
         expected="درگذشت پدر بزرگوارتان را صمیمانه تسلیت عرض می_کنم و برای ایشان علو درجات و برای شما صبر جزیل از خداوند منان مسئلت دارم.",
         keep=["بزرگوارتان", "می_کنم", "مسئلت", "را"], equiv=[["مسالت", "مسئلت"], ["علوی", "علو"]]),
    dict(id="S32", speaker="shop manager to staff", register="business colloquial",
         raw="سفارش شماره هزار و دویست رو بفرستین برای مشتری آدرس جدید داده خیابون ولیعصر پلاک چهل و دو نه چهل و سه",
         expected="سفارش شماره هزار و دویست رو بفرستین برای مشتری، آدرس جدید داده: خیابون ولیعصر، پلاک چهل و سه.",
         keep=["رو", "بفرستین", "خیابون"], must_keep=["ولیعصر", "هزار", "دویست"],
         selfcorr={"drop": "چهل و دو", "keep": "چهل و سه"}, equiv=[["ولی عصر", "ولیعصر"]]),
    dict(id="S33", speaker="student to classmate", register="colloquial",
         raw="استاد گفت پروژه پایانی باید شامل مقدمه روش تحقیق و نتیجه گیری باشه و حداقل ده تا منبع داشته باشه",
         expected="استاد گفت پروژه پایانی باید شامل مقدمه، روش تحقیق و نتیجه_گیری باشه و حداقل ده تا منبع داشته باشه.",
         keep=["باشه", "تا"], must_keep=["ده"], equiv=[["نتیجهگیری", "نتیجه گیری"]]),
    dict(id="S34", speaker="woman to friend", register="colloquial",
         raw="باشه عزیزم پس فردا میبینمت",
         expected="باشه عزیزم، پس فردا می_بینمت.",
         keep=["باشه", "می_بینمت"], equiv=[["پسفردا", "پس فردا"]]),
    dict(id="S35", speaker="grandfather to son", register="older colloquial",
         raw="پسرم این گوشی جدیده رو بلد نیستم کار کنم هر چی دکمه میزنم صفحه سیاه میشه یه سر بیا اینجا",
         expected="پسرم، این گوشی جدیده رو بلد نیستم کار کنم. هرچی دکمه می_زنم، صفحه سیاه می_شه. یه سر بیا اینجا.",
         keep=["جدیده", "رو", "می_شه", "یه", "می_زنم"], equiv=[["هر چی", "هرچی"]]),
    dict(id="S36", speaker="designer to client", register="mixed Persian-English",
         raw="سلام خانم احمدی پروپوزال رو آپدیت کردم و قیمتا رو هم اصلاح کردم لطفا یه نگاه بندازین فیدبک بدین",
         expected="سلام خانم احمدی، پروپوزال رو آپدیت کردم و قیمتا رو هم اصلاح کردم. لطفاً یه نگاه بندازین، فیدبک بدین.",
         keep=["قیمتا", "بندازین", "بدین", "رو", "یه"], must_keep=["احمدی"],
         equiv=[["proposal", "پروپوزال"], ["update", "آپدیت"], ["feedback", "فیدبک"]]),
]


def zw(value):
    if isinstance(value, str):
        return value.replace("_", Z)
    if isinstance(value, list):
        return [zw(v) for v in value]
    if isinstance(value, dict):
        return {k: zw(v) for k, v in value.items()}
    return value


def main():
    out = Path(__file__).with_name("samples.jsonl")
    with out.open("w", encoding="utf-8") as f:
        for s in S:
            row = {"fixes": [], "keep": [], "selfcorr": None, "must_keep": [], "optional_drop": [],
                   "equiv": [], "question": False, **s}
            for key in ("expected", "keep", "fixes", "selfcorr"):
                row[key] = zw(row[key])
            assert "_" not in row["raw"] and Z not in row["raw"], row["id"]
            f.write(json.dumps(row, ensure_ascii=False) + "\n")
    print(f"{len(S)} samples -> {out}")


if __name__ == "__main__":
    main()
