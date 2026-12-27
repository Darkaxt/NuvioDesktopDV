# Comment translation (Windows)

Issue #108; status lives there. The owner's request, 27 December 2026: "can we implement a auto-translation service for the
critics? Mailcraft uses some cores that run locally".

## Requirements

- **T1 Automatic.** A visible Trakt comment in another language is shown translated, in the title page's row and in the
  comment sheet alike. Comments already in the target language stay untouched and cause no work.
- **T2 Target.** The app's language by default, another one by choice, and a list of languages that are left alone. The
  settings are below the switch for Trakt comments and are kept on this computer.
- **T3 Original.** "Show original" and "Show translation" switch one comment, in both places at once.
- **T4 Nothing else changes.** Author, handle, rating, likes, date, lines and emoji stay as they are.
- **T5 Spoilers.** A hidden spoiler is neither shown nor translated before it is revealed.
- **T6 Local.** The text never leaves the computer. The translator and the language packs come from pinned addresses, are
  checked by size and SHA-256, and are fetched only when a language first needs them. After that it works offline.
- **T7 Never in the way.** The original is readable while a pack arrives or the translation runs, for a language without a
  pack, and after a failure, which offers another try. Scrolling past ends waiting work. The app's interface never waits.
- **T8 No wrong text.** Results belong to the exact text and languages, so an edited comment is translated anew and one
  comment never shows another one's translation.

## Design

- Language: Trakt's own tag. In 661 comments read on 27 December 2026 one was tagged wrongly, and it had no real words. The
  letters overrule the tag when they contradict it; only Latin letters under the tag of a language never written in them are
  a transcription and stay as they are.
- Translator: translateLocally with Mozilla's Firefox Translations packs, as in MailCraft: 57 languages to and from
  English; other pairs go through English. One process answers one text after another and ends after a minute without work.
- Lines, emoji, handles, hashtags and addresses are cut out before translating and put back, because the translator moves
  them. In a comment of a language never written in Latin letters, whole sentences and quoted titles in Latin letters stay
  too: they are another language. A name in Latin letters inside a sentence goes to the translator with it.
  A handle, hashtag or address ends at the first character that cannot belong to it, as text may follow without a space.
- Numbers alone cause no work. A tag without a pack whose language may use the letters found (Macedonian, Nepali) is
  believed: the comment stays as it is.
- The files are checked by size at every use and by SHA-256 once per run; a damaged one is fetched again on its own.
- The card is a five-line preview, so paragraphs run on there; the sheet keeps them.
- Android has no translator; nothing is shown there.

## Review focus

- Fast scrolling and paging through the sheet while a pack arrives.
- Two languages in one comment, only emoji or numbers, a very long comment.
- No network at the first use, a download cut off, the program ending in the middle of an answer.
- App language changed while a title is open.
