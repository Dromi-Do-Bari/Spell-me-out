"""Build ranked word lists and sparse next-word counts for the on-device decoder."""
from collections import Counter, defaultdict
from pathlib import Path
import re
import struct

# Everyday mobile phrases uncommon in the translation corpus. These are weighted
# like extra examples; the keyboard has no user dictionary or typing history.
CHAT = {
    'ru': '''привет как дела
привет как ты
привет всем
всем привет
как дела
как у тебя дела
как дела что делаешь
как твои дела
у меня всё хорошо
всё хорошо спасибо
доброе утро
добрый день
добрый вечер
спокойной ночи
до скорой встречи
до завтра
до свидания
хорошего дня
хороших выходных
спасибо большое
большое спасибо
спасибо за помощь
с днём рождения
с новым годом
да конечно
я тебя люблю
я уже дома
я сейчас приду
я буду через
я не знаю
я хочу сказать
ты где
давай встретимся завтра
напиши мне
позвони мне
отправь сообщение
скинь фото
сегодня вечером
завтра утром
хорошо договорились
здравствуйте
пожалуйста
клавиатура
телефон
интернет
андроид
русский язык
английский язык''',
    'en': '''hello world
hello how are you
hi how are you
how are you doing
how is it going
good morning
good morning everyone
good afternoon
good evening
good night
see you tomorrow
see you soon
see you later
talk to you later
thank you very much
thank you for
thanks for your help
you are welcome
have a nice day
have a good day
happy birthday
happy new year
i love you
i am going to
i will be there
i don't know
let me know
can you please
please send me
call me
text me
on my way
sounds good
no problem
keyboard
android
message
phone
internet''',
}


# Mobile vocabulary underrepresented in the translation sample. Supply a
# small prior for manual suggestions, below the automatic correction threshold.
MOBILE = {
    'ru': """подсказка подсказки подсказке подсказку подсказок подсказками подсказках
        опечатка опечатки опечатку опечаток опечаткой опечатками правописание
        автозамена автозамены автозамену автокоррекция автокоррекции автокоррекцию
        автодополнение автодополнения автоподбор исправление исправления исправлений
        орфография орфографии пунктуация пунктуации словарь словари словаря словаре
        словарю словарях словарный сочетание сочетания варианты вариантов
        курсор курсора курсором курсору выделение выделения выделить выделенный
        выделенные удаление удаления удалить перемещение перемещения
        раскладка раскладки раскладку раскладке раскладок клавиатура клавиатурой
        клавиатуры клавиатуре клавиатуру клавиша клавиши клавишу клавиш клавишей
        нажатие нажатия нажатии нажатий нажатиями зажатие зажатии удержание удержании
        ввод ввода вводить жест жесты жестов жестом свайп свайпы свайпом свайпа свайпов
        пробел пробелы пробела пробелом пробелу пробелов запятая запятой запятую
        регистр заглавные прописные строчные глиф глифы глифов символы символов
        эмодзи смайлик смайлики стикер стикеры стикеров стикерами
        интерфейс интерфейса обводка обводки анимация анимации скругление скругления
        всплывающее всплывающий отображение отображается шрифт шрифта шрифты
        телефон смартфон смартфона смартфоне экран экрана экране скриншот скриншоты
        приложение приложения приложении приложений обновление обновления обновить
        настройки настройках уведомление уведомления уведомлений мессенджер мессенджере
        чат чате чатах переписка переписке сообщения сообщений отправить отправлено
        скачать скачал скачала загрузка установить установил установила ссылка ссылку
        офлайн онлайн нейросеть нейросети модель модели андроиде прошивка прошивки""",
    'en': """suggestion suggestions suggested misspelling misspellings misspelled
        autocorrect autocorrection autocomplete autocompletion predictive
        spelling correction corrections corrected typo typos punctuation
        keyboard keyboards keycaps layout layouts keypress keystroke keystrokes
        cursor backspace spacebar uppercase lowercase selection swipe swipes swiping
        gesture gestures typing tapped tapping popup popups glyph glyphs
        emoji emojis smiley stickers clipboard smartphone touchscreen
        screenshots screenshot offline messaging messenger notification notifications
        app apps upload download downloaded settings android update updates""",
}


# Protect shortened names / fragments even when they are absent from this
# particular sample. Count 1 protects a word without making it an automatic correction.
KEEP = {
    'ru': """том тома тому томом томе мэри саня саша паша коля маша таня катя
        даша егор антон ваня оля лена кирилл артём артем илья настя серёжа сережа
        блин щас норм окей спс пжл стрим скинь скрин чаты созвон телега инет""",
    'en': """tom mary jonny jim bob ann john kate anna alex max joe foo btw pls
        lol imo idk thx asap ttyl ok yep yeah nah hi weren shouldn hadn couldn wouldn""",
}


def build(lang):
    counts = Counter()
    after = defaultdict(Counter)
    find = re.compile(r"[а-яё]+" if lang == 'ru' else r"[a-z]+(?:'[a-z]+)?").findall

    def add(text, n):
        words = find(text.lower())
        for i, word in enumerate(words):
            counts[word] += n
            if i:
                after[words[i-1]][word] += n
            if i > 1:
                after[' '.join(words[i-2:i])][word] += n

    with open('/tmp/spell-' + lang + '.txt', encoding='utf8') as corpus:
        for line in corpus:
            add(line, 1)
    if lang == 'en':
        for rank, word in enumerate(Path('/tmp/weights/words.txt').read_text().splitlines()):
            counts[word] += max(2, 60000 // (20 + rank))
    for phrase in CHAT[lang].splitlines():
        add(phrase, 320)
        # Sentence-initial phrases get their own conditional counts. For
        # example, "good morning" and "very good at" need different rankings.
        tokens = phrase.split()
        after['^'][tokens[0]] += 1
        if len(tokens) > 1:
            after['^ ' + tokens[0]][tokens[1]] += 4
    for word in MOBILE[lang].split():
        counts[word] = max(3, counts[word])
    for word in KEEP[lang].split():
        counts.setdefault(word, 1)
    # Keep rare entries as a veto against replacing correctly typed uncommon words.
    words = [w for w, _ in counts.most_common() if len(w) <= 24]
    ids = {w: i for i, w in enumerate(words)}
    contexts = {}
    for key, dist in after.items():
        pairs = [(ids[w], c) for w, c in dist.most_common(100 if key == "^" else 10) if (c >= 4 or key == "^") and w in ids]
        if pairs:
            contexts[key] = pairs
    with open('assets/' + lang + '.lex', 'wb') as out:
        def utf(s):
            data = s.encode()
            out.write(struct.pack('>H', len(data)) + data)
        out.write(struct.pack('>II', 0x4c455831, len(words)))
        for w in words:
            utf(w)
            out.write(struct.pack('>I', counts[w]))
        out.write(struct.pack('>I', len(contexts)))
        for key, pairs in contexts.items():
            utf(key)
            out.write(bytes([len(pairs)]))
            for idx, c in pairs:
                out.write(struct.pack('>II', idx, c))
    print(lang, len(words), 'words,', len(contexts), 'contexts')


if __name__ == '__main__':
    build('ru')
    build('en')
