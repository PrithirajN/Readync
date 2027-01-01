<p align="center">
  <img src="assets/banner.png" alt="Readync: your tracker, updated while you read. Sync KOReader, Kobo, CrossPoint and audiobook progress, highlights, ratings and reviews to Goodreads, StoryGraph, Hardcover, Fable, Pagebound and Seekquel" width="100%">
</p>

<p align="center">
  <a href="https://github.com/PrithirajN/Readync/releases/latest"><img alt="Latest release" src="https://img.shields.io/github/v/release/PrithirajN/Readync?style=flat-square&color=4A7A62&label=latest"></a>
  <a href="https://github.com/PrithirajN/Readync/releases"><img alt="Downloads" src="https://img.shields.io/github/downloads/PrithirajN/Readync/total?style=flat-square&color=2F5444"></a>
  <img alt="Android 8.0+" src="https://img.shields.io/badge/Android-8.0%2B-4A7A62?style=flat-square&logo=android&logoColor=white">
  <img alt="Free, no ads" src="https://img.shields.io/badge/free-no%20ads-2F5444?style=flat-square">
  <a href="LICENSE"><img alt="MIT licence" src="https://img.shields.io/badge/licence-MIT-4A7A62?style=flat-square"></a>
  <img alt="Kotlin and Jetpack Compose" src="https://img.shields.io/badge/Kotlin-Jetpack%20Compose-2F5444?style=flat-square&logo=kotlin&logoColor=white">
</p>

<p align="center">
  <a href="https://github.com/PrithirajN/Readync/releases/latest"><img alt="Download the APK" src="https://img.shields.io/badge/Download-the%20APK-FF4F5E?style=for-the-badge&logo=android&logoColor=white"></a>
  <a href="#install"><img alt="How to install" src="https://img.shields.io/badge/How%20to-install-8EA2FF?style=for-the-badge"></a>
</p>

<p align="center"><b>You read. Readync does the tracking.</b><br>
Read on your e-reader, a reading app, audiobooks or physical books. Readync marks your progress, finished books and ratings on the tracker you already use (Goodreads, StoryGraph, Hardcover and more), in the background.</p>

<p align="center">
  <img src="assets/demo.gif" alt="Readync with public-domain classics: the Library, Highlights, a Wrapped story guessing and counting up your pages, the Current era quib, and the quibs page" width="300">
</p>

<p align="center">
  <a href="#whats-new">What's new</a> ·
  <a href="#why-readync">Why</a> ·
  <a href="#how-it-works">How it works</a> ·
  <a href="#common-setups">Common setups</a> ·
  <a href="#features">Features</a> ·
  <a href="#supported-services">Services</a> ·
  <a href="#faq">FAQ</a> ·
  <a href="#source-code">Source code</a>
</p>

---

## What's new

<table>
<tr>
<td width="25%" valign="top">

**▶️ Play Books, from the app itself**<br>
<sub>Your books, audiobooks and progress, read from the Play Books app on your phone. Only in the <a href="#the-play-books-version">Play Books version</a>, which you get through Obtainium.</sub>

</td>
<td width="25%" valign="top">

**📡 KOReader, nothing installed**<br>
<sub>Point KOReader's own highlight export at your phone: highlights, notes, chapters and reading time come in over Wi-Fi.</sub>

</td>
<td width="25%" valign="top">

**📚 A live bookshelf**<br>
<sub>All of your reading on one page in Notion or Obsidian: shelves, log, goals, highlights and charts, kept up to date by itself. <a href="#the-live-bookshelf">Set it up</a>.</sub>

</td>
<td width="25%" valign="top">

**🖥️ calibre, both ways**<br>
<sub>Your place, highlights, status, dates, ratings and your own columns, through calibre's Content server. Nothing to install in calibre.</sub>

</td>
</tr>
</table>

<sub>Every change: <a href="https://github.com/PrithirajN/Readync/releases">Releases</a>.</sub>

## Why Readync

You read on an e-reader, a phone, an audiobook app or a paperback, and keep track on Goodreads, StoryGraph or Hardcover. **Readync keeps your tracker where your book is, in the background, so you never type a page number again.**

It starts simple: it asks where you read and which tracker you use, then shows only what those need. Highlights, stats and the rest are there when you switch them on.

<table>
<tr>
<td width="33%" valign="top">

### 🔄 Sync once
Progress, ratings, reviews and reading dates go to the tracker you use (**Hardcover, Goodreads, StoryGraph, Fable, Pagebound, Seekquel** and more) every 15 minutes. Never backwards, never twice. Moving between trackers? It can keep more than one in step.

</td>
<td width="33%" valign="top">

### ✍️ Keep every passage
Highlights and notes from your e-reader, a photo of a physical book or a screenshot, sent to your trackers and to **Readwise, Notion, Obsidian, Logseq, AnkiDroid** and more.

</td>
<td width="33%" valign="top">

### ✨ Enjoy your reading
Stats that tell you something, an animated **Wrapped** you can save as a video or GIFs, release alerts for your series, and your audiobook kept in step with the book, to the sentence.

</td>
</tr>
</table>

**Free, no ads, nothing locked**, made by one person. Your sign-ins stay on your phone.

| | Readync | By hand | A sync for one tracker |
| --- | :---: | :---: | :---: |
| Your tracker updated as you read | ✅ | typing it in | ✅ |
| From an e-reader, reading apps, audiobooks and physical books | ✅ | — | usually one |
| Highlights to trackers and notes apps | ✅ | copy and paste | rarely |
| Real reading dates, never backwards, never twice | ✅ | if you remember | partly |
| Moving trackers: more than one kept in step | ✅ | twice the typing | — |
| Stats, Wrapped and things to share | ✅ | — | — |
| Free, no account of ours, sign-ins on your phone | ✅ | ✅ | varies |

**Works with** Hardcover · Goodreads · StoryGraph · Fable · Pagebound · Seekquel · LibraryThing · Literal · BookWyrm · Open Library · CrossPoint · KOReader · Moon+ Reader · Librera · Kobo · PocketBook · Google Play Books ([through Obtainium only](#the-play-books-version)) · Readest · Embertale · Audiobookshelf · Jellyfin · Plex · Kavita · Komga · calibre · Calibre-Web · Readwise · Notion · Obsidian · Logseq · AnkiDroid · Threads · Bluesky · Mastodon · and [more](#supported-services).

## How it works

```mermaid
flowchart LR
    subgraph You read on
      A[CrossPoint e-reader]
      B[KOReader / KOSync]
      C[Physical books<br/>photo or barcode]
      D[Reading apps<br/>& audiobooks]
      E[Web novels]
    end
    A & B & C & D & E --> R((Readync<br/>on your phone))
    R --> T[Hardcover · Goodreads · StoryGraph<br/>Fable · Pagebound · Seekquel]
    R --> H[Readwise · Notion · Obsidian · Logseq · Anki · …]
    R --> S[Threads · Bluesky · Mastodon · X]
```

Everything runs on your phone: Readync talks to each service directly with your sign-in, and nothing goes through a server of ours.

## Common setups

Step-by-step guides are on [readync.github.io/guides](https://readync.github.io/guides).

### How do I sync KOReader with StoryGraph, Goodreads or Hardcover?
Turn on **Progress sync** in KOReader (Tools › Progress sync), add the same KOSync server under **Sync › Sources › KOReader (KOSync)** in Readync, and link your tracker. No KOReader plugin needed. Guides: [StoryGraph](https://readync.github.io/koreader-storygraph) · [Goodreads](https://readync.github.io/koreader-goodreads) · [Hardcover](https://readync.github.io/koreader-hardcover)

### How do I sync a Kobo with Goodreads or StoryGraph?
Add your Kobo account under **Sync › Sources › Kobo** (a code at kobo.com/activate), then link your tracker. Your Kobo's place goes on by itself. For books you copied onto the Kobo yourself, add **Kobo e-reader** too: it reads the Kobo's own library file (plug it into your phone, or over Wi-Fi). Guides: [Goodreads](https://readync.github.io/kobo-goodreads) · [StoryGraph](https://readync.github.io/kobo-storygraph)

### How do I sync an Xteink (CrossPoint) e-reader with Goodreads or StoryGraph?
Sign in to Readync with your CrossPoint Sync account and link your tracker; highlights and bookmarks come too. Guides: [Goodreads](https://readync.github.io/crosspoint-goodreads) · [StoryGraph](https://readync.github.io/crosspoint-storygraph)

### How do I sync Audiobookshelf with Goodreads or StoryGraph?
Add your server under **Sync › Sources › Audiobookshelf** and turn on "Send my Audiobookshelf reading to other trackers". Guides: [Goodreads](https://readync.github.io/audiobookshelf-goodreads) · [StoryGraph](https://readync.github.io/audiobookshelf-storygraph)

## At a glance

<p align="center">
  <img src="assets/features.png" alt="Six things Readync does: one sync to every tracker; highlights everywhere; your reading in numbers; an animated Wrapped; release alerts for your series; ebook and audiobook in step, to the sentence" width="100%">
</p>

It's printed like a risograph zine: bold spot inks on grained paper (dark plum by night, warm white by day), set in Fraunces and Literata. Each tab has its own ink. One small colour comes from the cover of the book you're reading: its ribbon, progress bar and spine. Titles slide into register, highlights sweep across, buttons stamp under your finger, and every motion rests when the phone's animations are off.

Five tabs: **Library** (your shelves, book pages and anything that needs you), **Highlights** (every passage, today's one, the daily review and what posts next), **Discover** (SFF news, releases in your series, price deals and your OPDS catalogs), **Stats** (your reading in numbers, and Wrapped) and **Sync** (trackers, reading apps, sharing and the sync log).

<p align="center">
  <img src="assets/screens.png" alt="Five screens with public-domain classics: Library with Middlemarch in progress and a 21-day streak; Highlights with the highlight of the day; a Wrapped scene, 5,538 pages this year; Stats with the day's quibs and 528 pages this week; the Current era quib, My classics era, with three covers" width="100%">
</p>
<p align="center"><sub>Screens with a library of public-domain classics.</sub></p>

### The first five minutes
- **A short welcome** says what Readync does, then: set up, or restore a backup.
- **Two questions**, everything as cards: where you read, and every tracker you use. Only here to share your highlights? Pick Notion, Obsidian, Readwise, X, Threads, Bluesky or Mastodon there, with or without a tracker.
- **Nearly there**: one page with only what your answers need, each ticked as you connect it. Do some now and the rest later; the same list waits on Library as **Getting started**.
- **A short tour** of where everything is, ending with your first sync.
- **The rest, a bit at a time**: once your first book has synced, Readync introduces its other features over two weeks. **Things you can do** (Sync › Settings) has the whole list, the tour and the welcome again.
- **Stuck?** While no book has synced yet, Readync asks now and then whether something is wrong. Write to [readync@proton.me](mailto:readync@proton.me) or [open an issue](https://github.com/PrithirajN/Readync/issues/new), with the file from Sync › Share diagnostics.

## Features

### 🔄 One sync, every tracker
- **Progress, reading dates, ratings and reviews** to Hardcover, Goodreads, StoryGraph, Fable, Pagebound and Seekquel, every 15 minutes, public or private per tracker.
- **Never backwards, never twice**: jumps to the endnotes, a reset device and the same passage from two readers are caught before anything goes out.
- **Matched for you**, and nothing lost when a site is down: updates wait their turn.

<details>
<summary>Show all</summary>

- **Automatic progress** to Hardcover, Goodreads, StoryGraph, Fable, Pagebound and Seekquel, every 15 minutes.
- **Public or private**, chosen per tracker.
- **Books matched for you**, with covers and descriptions; pick with one tap when it's unclear.
- **Real reading dates** sent to the trackers that take them.
- **Never sent backwards**: trackers keep the furthest place you've reached. A big jump back (a reset device, the wrong copy opened) asks before it's used, and a finished book opened again asks "Reading it again?" once.
- **One post per passage**: the same highlight arriving from two readers goes to each tracker once, and an edited one replaces its old entry where the tracker allows.
- **The same book twice?** Two copies that look alike ask to be joined or kept apart; nothing is joined by itself.
- **Jumps aren't progress**: opening the contents or the endnotes moves your place far ahead for a moment; a big jump forward waits until you read on from there, so it never sticks on your trackers. Goodreads and Fable don't get progress that's over a day old, so friends' feeds don't see stale updates.
- **Your shelves, favourites and owned books** (a book's ⋯ › Edit book): turn on "Send to your trackers" and they go on as Goodreads shelves, StoryGraph tags, Pagebound shelves, Fable lists and LibraryThing collections, with favourites and owned where a tracker has them. Your BookOrbit shelves come in by themselves. Only what Readync put there is ever taken off.
- **Stricter matching**: a box set, omnibus, study guide, summary or full-cast adaptation is never matched on its own to the book itself, and "Volume II", "Book Two" and "#2" are the same volume.
- **Nothing lost when a site struggles**: a tracker that's busy, rate-limiting or down keeps your updates queued (without counting them as failed) and is left alone for a while before it's asked again. Goodreads' and StoryGraph's bot checks are cleared the way a browser would, instead of asking you to sign in again, and only a real sign-out does. Reading dates a tracker didn't take are tried again on the next syncs.

</details>

### ✍️ Highlights, ratings and reviews
- **Highlights and notes** to every tracker that takes them, checked by you first if you like.
- **Rate once, everywhere**: stars in tenths and a Markdown review with spoiler tags.
- **Export** to Readwise, Notion, Obsidian, Logseq, AnkiDroid and ten more, or snap a page of a physical book.

<details>
<summary>Show all</summary>

- **Highlights and notes** go to every tracker that takes them (some are opt-in).
- **Rate once, everywhere**: stars in tenths and a Markdown review, spoiler tags included.
- **Check before sending** (optional): mark each new highlight fine, a spoiler or private. No AI.
- **One highlight, one tracker**: send a single passage to just the tracker you pick, even one with Send highlights off, or from a book you haven't sent anywhere. Highlights made before you turned Send highlights on can be sent too, in a tap. Where a tracker can be read back (Hardcover, StoryGraph), it's checked first so nothing doubles.
- **Export** to Readwise, Notion, Obsidian, Logseq, AnkiDroid, Screvi, Tana, Zotero, Reflect, Mem, Roam, Google Docs, Telegram, Discord or your own webhook (with a token, and your progress and finishes too) after each sync, or save them all as Markdown, CSV or a Kindle “My Clippings.txt”.
- **Snap a page** from a physical book or a screenshot and the highlighted passage is saved. In English and other Latin-alphabet languages, and 37 more, from Hindi, Bengali and Tamil to Arabic, Russian and Japanese; all read on your phone.

<details>
<summary>More on highlights</summary>

- Seekquel also gets the time you read on your CrossPoint and the pages it covered, day by day.
- **Ratings with CrossPoint Sync**: your stars on CrossPoint books go to CrossPoint Sync, and ones you set there come back to Readync (and on to your trackers).
- Hardcover, StoryGraph and Seekquel get highlights by default; Goodreads, Pagebound and Fable when you turn them on.
- A spoiler goes behind Fable's, Pagebound's and Threads' spoiler tap, to private journals as it is, and to Goodreads and Micro.blog held back or with a warning, as you choose. Waiting highlights show on the Highlight of the day card and each book's Highlights tab.
- **A live bookshelf in Notion or Obsidian**: one page with all of your reading, kept up to date after each sync. What you're on, your shelves, a log of each day, goals with achievements, highlights in their own colours, challenges and charts, and a page for every book. Three looks. [How to set it up](#the-live-bookshelf).

  <img src="assets/notion/looks.png" alt="The bookshelf's three looks: Print shop, Midnight library and Garden shelf" width="100%">

- Readwise gets them for its daily review; Notion gets a page per book with its cover; Obsidian gets a Markdown note per book, keeping anything you write around it.
- **calibre, both ways**, through its own Content server on your network. Your place, highlights with notes and colours, and bookmarks meet in calibre's browser reader and in Readync; your columns give and take progress, status, dates, rating, review and reading time. Only books already in calibre are changed, only books you've started come from it, and nothing you typed yourself on either side is replaced.
- Screvi gets them too once you approve a code in Screvi (beta): CrossPoint books land on the same file there when it came from Screvi's catalog.
- Readwise's own highlights (Kindle, Apple Books, Kobo, physical books) can come back onto the same books here, with a switch on its export page; books that aren't in your library aren't added.
</details>

</details>

### 📖 Any way you read
- **CrossPoint, KOReader, Moon+ Reader, Librera** and twenty reading apps and audiobook servers.
- **Physical books** by a photo of the page or the barcode; **web novels** with new-chapter alerts.
- **Audiobook and ebook in step**, chapter by chapter and, on Audiobookshelf, to the sentence.

<details>
<summary>Show all</summary>

- **E-readers**: CrossPoint Sync, or KOReader through a KOSync server (your own included: a certificate you made is trusted once it's installed on the phone). No CrossPoint? Pick "I don't use CrossPoint" at sign-in and start from any other source.
- **One "Add a source" list** under Sync, with each service's own icon, grouped and tagged (e-reader, reading app, audiobooks, server…) and searchable.
- **Kindle highlights and notes** from the Kindle's own *My Clippings.txt*: you see what's in the file before anything is added, and clippings already there aren't added twice.
- **KOReader highlights, notes and bookmarks** from its own files on the same phone, over your Wi-Fi from KOReader on a Kindle, Kobo or PocketBook (its built-in SSH server, no plugin), or from HighlightSync / AnnotationSync on WebDAV.
- **KOReader plugins**: highlights marked with [KOnnotation Suite](https://github.com/dd-bug/konnotation.koplugin) come in with their names ("felt › lol", or just the label or category, as you like), read from your presets, with their stickers beside the note and, if you want, stuck on share pictures; handwriting from [Pencil](https://github.com/mysticknits/pencil.koplugin) comes in as handwritten notes with their pictures, the words read on your phone, kept here until you choose to send one. Both from KOReader's own files (on this phone or over its SSH server). Sticker packs: every pack on the reader, your own (a zip, a folder or your photos) and free ones ([OpenMoji](https://openmoji.org), CC BY-SA 4.0; [Noto Emoji](https://github.com/googlefonts/noto-emoji), Apache 2.0; [Twemoji](https://github.com/jdecked/twemoji), CC BY 4.0), and a pack can go back to the reader over SSH.
- **Highlights as you drew them**: fill, underline, wavy, dotted, strikethrough, invert and more, in their colours; change a highlight's colour, style, label or sticker in Readync. A **Notebook** view (like KOReader's Annotations Viewer) sets a book's highlights out as a commonplace book: by chapter or in pages, filtered by label, sorted by place or date.
- **KOReader ratings and reviews**: the stars and review on KOReader's book status page are read from its own files (on the same phone, or over Wi-Fi with its SSH server) and go to your trackers, when the book has none in Readync yet.
- **KOReader with nothing installed, through its own Calibre connection**: tap *Receive from KOReader* in Readync, then *Calibre › Connect* in KOReader (on home Wi-Fi or your phone's hotspot). KOReader finds Readync by itself; with its Calibre inbox set to the reader's whole storage, every book it has opened comes in: where you are, highlights, notes, bookmarks, rating and review, wherever KOReader keeps its book settings. Readync only reads; an optional password keeps other devices out.
- **KOReader with nothing installed, through its highlight export and Cloud sync**: tap *Receive from KOReader* in Readync and point KOReader's own *Export highlights › XMNote* at your phone's address: every book's highlights, notes, chapters, finished status and reading time per day come in. Add KOReader's *Json* export, uploaded to Readync from KOReader's Cloud storage, and each highlight keeps its style, colour and place in the book. KOReader's statistics *Cloud sync* can use Readync as its WebDAV server too, for full reading statistics. Same Wi-Fi or your phone's hotspot; an optional password for the WebDAV.
- **Moon+ Reader** through its WebDAV sync, and **Librera** through its sync folder.
- **Physical books**: photograph the page you're on, or point the camera at its ISBN to add one: the barcode, or the number printed on the copyright page, read live (with the torch if the room's dim). A copyright page listing several print editions (hardback, paperback, collector's) shows them all to tap yours. The ISBN is looked up on the trackers you add books from, then Goodreads (no sign-in) and Open Library.
- **Web novels, webtoons and fan fiction** (Royal Road, AO3, Scribble Hub, Wattpad, Webtoon…) with new-chapter alerts. Share a story's page from your browser (an AO3 work, say) to Readync and it's added as a book, with its title, author and cover. Your Royal Road follows and Novel Updates reading list can be brought in as Want to Read (Sync › Sources › Web novels you follow).
- **ARC reviews** (beta): your shelf on NetGalley, Edelweiss+, BookSirens or Booksprout comes in as books, each with when its review is due or it archives. Reminders three days before, "Needs you" when one is close, the deadline on the book and in your library, and your feedback ratio in Stats. Give feedback copies your review and opens the site's form; Readync never sends anything to these sites (Sync › Sources › ARC reviews). Past ARCs (NetGalley's Feedback Sent) come in too, from your trackers when they have them, so nothing is added or sent twice.
- **BookFunnel**: the books in your BookFunnel library (reader magnets, review copies, bonus stories) come in on Want to read with their covers, read from my.bookfunnel.com after you sign in there, and every 12 hours after. A book from it has Read on BookFunnel and its download page. Readync only reads it (Sync › Sources › BookFunnel).
- **Your alerts** (Discover › Releases › Settings): follow any author, read or not, and genres; you hear of their newly announced books once, and, with NetGalley linked, when it lists a new book by an author you follow.
- **Send to CrossPoint** over your Wi-Fi (Sync › Devices): a book's copy, an EPUB from any app or catalog, or a web novel. **Find a web novel** on Royal Road, Scribble Hub or AO3 (search, a link, or Royal Road's lists by genre), download it as one EPUB with a cover, and **Update** / **Check all** / **Update all** add only new chapters, with your reading place and highlights kept.
- **Reading apps and audiobooks**: Audiobookshelf, Jellyfin, Emby, BookFusion, BookOrbit, Kavita, Komga, Grimmory (BookLore), calibre, Calibre-Web, Stump, Kobo, PocketBook, Plex, Readest, Readwise Reader, Readwise Books, Storyteller, Spotify, Storytel, hoopla, Everand and Micro.blog.
- **Manga and comics from Mihon**: its backups become volumes on your trackers ("Chainsaw Man, Vol. 5" at 49%; comics by the collected volume that holds each issue; trades, graphic novels and one-shots as books of their own, by your page in them), down to the page. On this phone, share a backup to Readync or pick Mihon's backup folder. On a tablet or another phone, the small **Send to Readync** app sends each backup there, made by you (saved in Mihon's folder: within seconds) or automatically, sealed with a key only your two devices have. AniList and MyAnimeList lists come in too.
- **More trackers**: Literal, BookWyrm (any instance) and Open Library's Reading Log, and MyAnimeList, Kitsu and MangaDex for manga and light novels (MangaDex gets chapters you read marked read, through your own personal API client). Google Play Books is a reading app under Sources, only in the [Play Books version](#the-play-books-version), which you get through Obtainium: your ebooks, audiobooks and progress are read from the Play Books app on the same phone through two optional permissions. A screen reader that only sees Play Books gives progress from its library, a one-time scan, and Send to Play Books, which opens a book there and moves it to your page. For audiobooks, Notification access follows Play Books' player to the second and jumps straight to your spot. There's no Google sign-in.

<details>
<summary>More on sources</summary>

- KOReader highlights and bookmarks can be put on a CrossPoint device (highlights **on their exact words**), and CrossPoint highlights and bookmarks go back to KOReader: over Wi-Fi with no plugin (KOReader takes them in when you next open the book, KOReader 2025.04 or later), or through HighlightSync / AnnotationSync. A book known only by KOReader's ID can be named from its highlights' own words.
- **Bookmarks**: your CrossPoint bookmarks on each book, with their page from the book's EPUB; turn one into a highlight by tapping its first and last word, the whole page, a photo of the screen, or typed words. Handy on readers without touch. Add a book's EPUB yourself, or copy it from KOReader.
- Web novels are linked from the link inside your EPUB (FanFicFare, WebToEpub) or found by title. The book page shows your chapter and how many are out past your copy.
- Audiobooks keep pace with the ebook **chapter by chapter**: the audiobook's chapters are matched to the book's by their titles (from the server's ebook, or the book's copy on the phone: from your catalogs, an EPUB file you pick, or your CrossPoint over Wi-Fi, fetched by itself for a book with an audiobook), so intros and credits don't throw the place off. On Audiobookshelf the place is then made **exact to the sentence**: a minute and a half of the audio around it is fetched and the narrator's pauses (breaths between sentences, longer waits at paragraph ends and breaks) are lined up with where the book's sentences and paragraphs end. When the pauses aren't sure, the phone's own offline voice reads that stretch of the book and its sound is laid along the narrator's (taken only when it clearly fits; works with the voice your phone already has for the book's language). When that isn't sure either and you have Gemma 4 as the on-device AI, a few seconds are played to it and the words it hears are found in the book. All on the phone; nothing is kept, and each place found makes the next one more exact. **Match chapters** sets them by hand, **Resume in Spotify** starts from your place, and **Not the right spot?** fixes the match. A service also linked on your crosspoint-sync server is never sent the same thing twice.
</details>

</details>

### 🎁 Made from your reading
- **Wrapped**: your month or year as an animated story, saved as one video or a GIF per scene.
- **Leave a book out of your stats**: it keeps syncing, but isn't in any count, chart or Wrapped (the book's ⋯ menu).
- **Quote cards, moving quotes and book recaps**, posted to Threads, Bluesky, Mastodon or X in a tap.
- **Quibs**: more than thirty little things your reading says about you, each ending on a picture to share.

<details>
<summary>Show all</summary>

- **Quote cards**: nine looks, from Book card (15 layouts) and Book photo to System window, coloured from the cover.
- **Moving quotes**: a highlight as a short video for Reels, Stories or Threads, made in a live studio.
- **Book recap**: a finished book in numbers, as a 15-second video or a carousel of one-stat pictures.
- **Wrapped**: your month or year in reading as a live, animated story in the spirit of Spotify's and YouTube's year-end recaps: colour-field scenes with numbers that count up and covers that fly in, a "guess your pages" and a "guess your most-highlighted book" moment, a countdown of your top five to tap through, your reading clock, your year in seasons, your reading era, down to your reader type. Save the whole story as one video, every scene as its own looping GIF, or just the one showing; share a scene as a video, a GIF or a picture; or post a scene's picture to Threads or X.
- **Shelf poster**: a year's books as spines on a shelf or a wall of covers.
- **Play**: quibs, little things your reading says about you (after Shelf's micro-apps), each ending on a picture to share. Every day: a vibe check, yesterday's scratch card, a door a day for seven days, your reading forecast, a line of the day from your own highlights, your reading battery, your week. Who you are: your reader archetype, your book boyfriend type, your reading love language, your reading age, your book soulmate, your current era, book tarot. Your pile: TBR survival odds, your relationship status with your TBR, next by mood, a read for the season, your release radar, your reading future. Scores: roast my shelf, taste matrix, how mainstream, how pretentious, day-one reader, book money. Packs: your book as a coffee order, your reading bag, what's on your shelf, a drawn reading nook, your pinned five. Then vs now. Games: a Book World Cup, and rate your recent reads (the stars go to your trackers). On the Stats tab. Each quib's facts about your books (first year, how widely read, genres) come from Open Library and Google Books with no account needed, and from Hardcover, StoryGraph or Seekquel when you've linked them (moods and tropes only come from those three); a quib without enough to go on says what it needs, how far along you are, and what fills it in.
- **Share cards**: single pictures made of your books' own covers, for a week, a month, three months, a year or all time, and more for one book; dark or light; story, 4:5 or square. **Stories**, about what happened rather than how much: the book you **almost quit** and what you read instead, **the night it got you**, **two truths and a lie** and **guess the book** for your friends (the answer is a second picture), a **blackout poem** from the lines you marked, your year **as a novel** with a cover spliced from yours, how one book **led to the next**, a cover stretched by **where you raced and crawled**, and guesses about your next year, **sealed** until December. **Wrap-ups**: a cover mosaic in colour order with your numbers set into it, a bento box, a newspaper front page, a magazine cover, a contact sheet and then and now. **Favourites**: a podium, superlatives as snapshots, your authors with their books, your top ten, your reader type in four letters, and your covers' colours. **By month and genre**: a pile of covers a month, a shelf a genre, a wheel, and the years your books come from. **Just for fun**: a periodic table and a board game. **Classics**, in the app's inks: a till **receipt**, a month **calendar** of covers, a cover collage with your stars, your streak, your goal, a mood map, a **tier list** from your stars, **trope bingo** filled in by what you finished, **A to Z**, a **book tower** (as tall as a giraffe?), your **reading fingerprint** (when in the day you read), **you vs the world** (your stars against other readers'), a **DNF graveyard**, a speedometer by genre, **where you underline** (and the word you mark most), and web novel chapters read. For a book: currently reading, **now playing** (with your real time left), your last sitting, a **boarding pass**, a library **date card** stamped with the days you read it, a **book barcode** of where your time went, a **trading card**, its **heartbeat** (your pace through it), a book report, and how it made you feel. Each opens from where its numbers already are: a card's Share on the Stats tab, Your year, a book's page, Highlights.
- **Post to Threads** in a tap, or let a book's new highlights go up after a sync (off until you turn it on).
- **Post to X**: the X app opens with the picture and words filled in; or let each Threads post wait for X, with a notification at your chosen time each day that opens X filled in, for one tap.
- **Next up** (Sync › Sharing): each coming post opens to show its cards and words as they'll go up and every passage in it; edit a passage, leave one out, post it now, or don't post it. Everything waiting for X is there too, with its words to change and Post on X now for when the notification went by.
- **Bluesky and Mastodon**: what goes up on Threads goes up on each of them too, with the same words and pictures (an app password for Bluesky, any Mastodon server's token).
- **One phone sends**: with Readync on two phones, only one sends progress, highlights, reviews and posts, so nothing goes out twice (the other still shows everything). With one phone there's nothing to set; restoring a backup asks whether Readync stays on your other phone too.
- **Daily review**, a **reading timer** for physical books, and **Who's this?** for characters (on-device AI, no spoilers).

<details>
<summary>More on what you can make</summary>

- **Book recap** stats: days, pages, words, a bar per day, how steadily you read, pace, highlights and where they fall, against your usual and your year.
- **Wrapped** scenes and pictures: pages and days (with a guess first), hours, streaks, your reading clock, your seasons, your top-five countdown, your most-highlighted book (as a guess), your reading era, month by month, books finished, lengths, time to finish, ratings, genres and moods, new authors, how it compares with the stretch before, and everything on one card. Books from imported history count too.
- **Moving quotes**: typewriter, word by word, highlighter sweep, kinetic words or a slow fade, over the cover, its colour, night or paper; story, post or square. Everything moves by one set of motion rules (springs that settle, cascades that quicken, a slow camera drift with depth, time to read), and each video loops with no jump. Behind the words is a sketchbook in the app's own inks: hand-drawn doodles that suit the book (moons and crowns for fantasy, rockets for science fiction, ghosts for horror, hearts for romance), drawing themselves in, with washi tape and confetti. Or the book's own world, made in 3D from the book: the cover's colours, and a landscape that suits its genre and is different for every title (crystals and embers over mountains, a ringed planet and a starfield to fly through, mist and dead trees under a moon, a city in the rain, ruins under falling ash, a forest of turning leaves), with parallax, drifting fog and light. Or pick another. Keep it as a video, a photo of the moment it settles, or a **motion photo** that plays when you press it in your gallery.
- Quote cards with **Copies for quotes** (see Discover › Catalogs) show the real lines around your passage without photographing the page.
</details>

</details>

### 📊 Stats that tell you something
- **When you'll finish** each book at your pace, your rhythm, your genres month by month and your year.
- **Every reading day** as a timeline and a calendar, and your time with each book.

<details>
<summary>Show all</summary>

- **Stats, in sections**: *Now* (today and the week; when each book you're reading will be done at your pace, with a finish-by day and the pages a day it takes; the week's recap to share, and a Sunday-evening notification with it; what you were reading on this day in other years), *Patterns* (this month against last month to the same day, your rhythm, when you read, reading days, and your reading speed in pages an hour, by genre), *You* (your genre mix month by month and what's rising, your stars against other readers', gut vs rubric, and where you tend to set books aside), *Up next* (your series and what's next in each, and your to-read pile: its size, the book waiting longest, how long it would take, and short ones to finish this week) and *Your year* (the goal as pages a day, your year's pages as a stack, milestone stamps, and Wrapped).
- **Your reading, shown more ways**: *Today, hour by hour* (when you read today, and which book); a *Timeline* of every day (started, read 44 pages · 1 h 44 min · 37% to 57%, finished); a *Calendar* for each month with a bar per book on the days you read it, and the month's totals; *day of the week* under When you read; *How you rate* (your stars spread out, the average, the one you give most). On each book: *Your time with it* (time read, sessions, a typical and the longest one, seconds a page, pages an hour, words a minute when there's a copy here, time left and the day it'd be done) and *Where the time went* (a bar per 5% of the book, taller where you were slower). Ideas from KOReader's statistics, KoShelf, Readest, CrossPoint Sync and Openreads.
- **Fold what you don't need**: each Stats section (Patterns, You, Up next, Your year) folds away with a tap and stays folded.
- **Library checks and a rating rubric** on the Stats tab: books whose dates or page counts would throw your numbers off, and scores on what matters to you beside your stars (with a gut-vs-rubric chart).
- **Your rhythm** on the Stats tab: the weekdays you read most (with your big day named), your best day and longest run ever, and what an ordinary reading day holds in pages and minutes.
- **When you read**: the hours of the day you read in, from the reading sessions your CrossPoint device measures (firmware 2.1 or later), with how many sessions, a typical one and your longest.
- **Your year** on the Stats tab, all in one place: Wrapped, the year's set of pictures, your top 10 or 20 as one ranked image, and the shelf poster.

</details>

### 🧭 Before, during and after a book
- **In a shop?** Scan a book: already yours? cheapest price? content warnings? how its series stands?
- **Where was I?** The story up to your page and never past it, and your hard no's flagged everywhere.

<details>
<summary>Show all</summary>

- **In a shop? Check a book**: scan its barcode (or long-press the app icon › Check a book) and see at once whether it's already yours (or lent out), the cheapest price online against the cover's, its ratings, content warnings and how its series stands. Your library and bookshop cards are there too, as barcodes to show at the counter.
- **The series as a whole**, on a book's page: whether a next book is coming (and when), or the series has gone quiet for years; every entry in reading order, novellas between the books included, with the ones you've read ticked.
- **Your hard no's**: tap any content warning to make it one, and books with it are flagged wherever they show up. A book's spice level, and how it ends (happy, bittersweet, a cliffhanger) behind a tap, when readers have tagged it.
- **Back after a while?** A book you haven't opened in ten days offers "Where was I?": the story up to your page, nothing past it. A new book in your series comes with a catch-up on the one before.
- **Got a few minutes?** What 15 minutes, half an hour or an hour comes to in pages at your speed in that book, and the time to the end.
- **Reading mode**: a reading session can quiet the phone (Do Not Disturb, put back after) and play a soft rain-like hush. A bedtime nudge (under the streak) suggests your book instead of the scroll.
- **Pen marks and margin notes**: snap a page you've underlined and written on, and the on-device AI picks the underlined passage and your note.
- **Quote → book**: share or paste a quote (or a screenshot of one) and Readync says which book it's from.
- **Go deeper**: the author's interviews, podcasts and readers' discussions; and with a copy of the book, the food in it, with a recipe search for each dish.
- **On screen**: a film or series of a book in the news shows on its page: read it before you watch.
- **Where's that book?** Shelf photos remember where each book stands at home; search "living room" in Library.
- **Remember what you read**: non-fiction highlights you keep in the daily review come back after 3, 7, 21 and 60 days.
- **Friends' shelves** (through your Goodreads): gift ideas from a friend's Want to Read with today's prices (Deals), and a shelf match (Stats) with what each of you should read next.
- **Nearby** (Discover › Catalogs): bookshops, libraries and books set around you or a city you're travelling to, and events in the news for authors you read.

</details>

### 📚 Your collection
- **The books you own**, the gaps in your series, and your real bookcases drawn with every spine.

<details>
<summary>Show all</summary>

- **The books you own**, with format, price paid and where: scan the barcodes on your shelves, or mark any book. Owned books you haven't started wait off your trackers, with what they're worth.
- **Series gaps**: the books missing between the ones you own, and the next one to read, with price tracking in a tap.
- **Your shelves, drawn**: build your real bookcases (tall, cube grid, floating ledges, low), each spine as thick as its page count in its cover's colour, arranged by series, author, genre or colour. A series wears matching spines (one colour, the same bands, its numbers at the foot). Tap a spine to lift the book out in 3D: turn it with a finger, and flip it to see your stars and review on the back.
- **What it's worth**: your owned books as a wall of covers with their prices (what you paid, else the price tracker's latest), and the total as a shop receipt to save or share.
- **A calendar** of reading days, starts and finishes, books added, releases and price drops, and **stamps** for milestones.
- **A reading journal** on every book (its Journal tab, and "Write in your journal" on the Library's front): a line or a tap on a preset (Couldn't put it down, Slow going…), kept with the page you were on. After a reading session a notification asks how it went; answer right in the notification.
- **A journal page** for any book: cover taped on, your dates, stars, journal, review and highlights, in handwriting, to share.

</details>

### 🔭 Discover
- **Releases** in your series counted down, **SFF news**, and all your **OPDS catalogs** searched at once.
- **Prices in your country's shops**, with an alert when one drops under your target.
- **Books in a post**: share a TikTok, Instagram or Threads post and the books it names are found.

<details>
<summary>Show all</summary>

- **Discover › Catalogs**: the 50 newest books across all your OPDS servers, and every server searched at once, with download details and paste-a-list setup.
- **Books in a post**: paste or share a TikTok, Instagram, Threads, X or YouTube post, or a quote (or screenshots or a screen recording of one, read on your phone frame by frame) and the books it names are found (caption, the words on every picture of a carousel, hashtags; comparisons like "X meets Y" left out), checked against Goodreads, Google Books and Open Library (a book the caption and cover both name is kept even before they list it), then added to Want to Read or price-tracked; tap a cover for Details (a short description, the rating on each of your sites and overall, and genres). Read in the background with a notification when done, so you can share and go back to scrolling. Missed one? Tap it among the words read on the picture, or type its title. With an on-device AI model that can see (Gemma 4), covers the text reader can't make out (stylised lettering, Bengali and other scripts) are read by the model, each cover shown with what it was taken for, and a live notification shows how far it's got.
- **Copies for quotes**: books you're reading kept privately inside the app, for the lines around your quotes.
- **Price tracker** in your country: pick where you buy books (Deals › Shops in…; it starts as your phone's country, and is kept on your phone). In India: Amazon.in, Bookswagon, Atlantic Books, Crossword, Champaca and Kitabay (and Boichitro for Bengali books); in the UK: Amazon.co.uk, Waterstones and Blackwell's; in the US, Germany, France, Spain, Italy and the Netherlands: that country's Amazon and Blackwell's; in Canada, Australia, Japan, Singapore, the UAE, Brazil and Mexico: that country's Amazon. Prices are shown in that country's money, and a pasted Amazon page from another country is tracked there. Everywhere, plus any other bookshop's page you give it (Flipkart, Ubuy…). Imported copies are marked (Atlantic's "ships in 18–21 days", Champaca's international titles, Ubuy's shipping and customs left out of its price), and Kitabay's used copies are shown but only count as the best price when no new one is in stock; with your own target price. Only the book's own author counts (a different book of the same name is left out), and an edition the shop can sell you comes before a sold-out one.
  Add a book by sharing a bookshop's page to Readync (or pasting it), or import a whole list: an Amazon wish list, your Bookswagon, Atlantic Books, Crossword, Kitabay or Champaca wishlist, or a CSV file (a Goodreads or StoryGraph export included). It's checked twice a day in the background, and you're told when a price is under your target, or 10% under the lowest seen.
- **Discover › Releases**: one page. At the top, the **waiting room**: the next book you're waiting for (or any one you tap), its cover big, the days to go, your series drawn as a strip (read, still to read, this one), how long ago you read the one before, its Goodreads rating and pages and today's price. Under it, your releases stand face-out on two ledges, out now and coming: the next book in each series you read, new books by authors you've finished (from Goodreads, with each book's expected day), and new manga and web-novel chapters. Each one shows where you are in the series (and what to read first), your highlights from the book before it as a catch-up, and the news that mentions it; want it, watch its price (or have it watched on release day), find it on your servers or put its day in your calendar in a tap. Delays are marked, and what's new since you last looked. **Coming soon**, further down the same page (chips narrow it to yours or to what's coming): every new fantasy, science fiction, horror, YA, romantasy and crossover book from Reactor's monthly lists, upcoming LitRPG and progression fantasy (Aethon's and Shadow Alley Press's catalogues, LitRPG Radar's release calendar and SequelWatch), manga (VIZ and Seven Seas) and comics (Marvel, Dark Horse, and with a free Metron API token, new #1s from every publisher), each book shown once however many places list it. With Metron, your Metron pull list's issues also come into your own releases, counted down and books announced in your News and socials, stood face-out on a ledge a week like a bookshop's new-arrivals wall (bigger the more readers want them), each with a tag giving its series and number or that it stands alone, its Goodreads rating and its day. Take one down for its pages, when it first came out, genres and translators, or sort a week as a deck: swipe right to want it, left to skip, up to watch its price. Comics and manga stand on their own shelf under each week's books. News and releases are looked at every few hours by themselves, even with the app closed.
- **Discover › News**: SFF news set like a magazine, with a Screen view for films and series, and a clean reader.

</details>

### 🪄 Everyday touches
- **Two looks**: Riso (printed paper and bright inks) or Highlighter (calm ink navy at night, clean white by day, with marker yellow and pink: your last highlight marked on the Library, progress drawn as marker strokes). Pick one in Sync › Settings › Sync settings › Look.
- **Backups on a schedule** to the phone, Google Drive or WebDAV, ready to carry on from on a new phone.
- **Widgets, Live Updates**, a Quick Settings tile, and touches you can feel.
- **New versions told to you**: a notification and a popup with what's new when an update is out (once per version; turn it off in Settings › App update). Update opens Obtainium, or the release page.

<details>
<summary>Show all</summary>

- **Reading log** under Sync › Your data: every book as an Excel or CSV file.
- **Import your history** from Goodreads, StoryGraph, Hardcover, Seekquel or KOReader.
- **Setting a book aside** (Did not finish): a short scene in its genre (embers for fantasy, stars for science fiction, petals for romance, rain for thrillers, loose pages for non-fiction, leaves for the rest), and your choice of taking it off your bookcases and counting it toward this year's books.
- **Live Updates** (Android 16): a reading session's timer, a catalog download and a sync you started stay at the top of your notifications, with a chip by the clock.
- **Things you can feel**: the Library's ribbon tightens under your finger and clicks when it opens your book; pull Library, Highlights, News or Sync down to sync or refresh (Releases to look for new books); cards dip under your finger where you press; hold a cover to lift and tilt it; hold a day on the Stats heatmap and slide to feel your way through the weeks; chips, switches and list ends each have their own touch feedback (it follows your phone's touch-feedback setting).
- **Widgets**, a Quick Settings tile and app shortcuts.
- **Backups on a schedule** (twice a day to weekly), locked with a password only you know: on the phone, and if you want in Google Drive or on a WebDAV server (Nextcloud, Koofr, a NAS). Each holds everything a new phone needs to carry on exactly where you were: your library and place in every book, highlights, sign-ins, settings, photos and book files. On a new phone, **Carry on from a backup** finds it (connecting Drive or WebDAV shows the backups already there). Or a data-only copy to merge into another phone.
- **Share diagnostics** (Sync › Log): a file with what each tracker and book is doing, to send when something won't sync (never your passwords or sign-ins).
- Optional **on-device AI**. Nothing leaves your phone.
- **Catalogs** work with Calibre-Web, Calibre's server, Kavita, Komga, Stump, COPS and Project Gutenberg (OPDS 1 and 2). The same book on several servers shows once; sign-ins stay on the phone and go only to their own server.
- **SFF news**: For you, Latest, Screen, Genres and Saved; articles in Lora with a drop cap and an AI menu to sum up or check for spoilers.
- **Import** keeps what's already in Readync, sends nothing to your trackers, and brings day-by-day reading where the source has it.

</details>

## Coming next

Being built, not ready yet:

- **The reading room**: your library as a room you can walk into, in 3D on the phone: your books on its shelves at their real thickness, what you're reading open on the table at your page, an armchair to read in.

## Install

1. Open the **[latest release](https://github.com/PrithirajN/Readync/releases/latest)** on your Android phone.
2. Download `Readync.apk` under **Assets**.
3. Open it. If Android asks, allow installs from your browser.
4. Sign in to CrossPoint Sync (or pick "I don't use CrossPoint"), then add your sources and link your trackers under **Sync**.
   Moving from another phone? Pick **Restore a backup** on the welcome screen instead.

**Read in Google Play Books?** Get the [Play Books version](#the-play-books-version) through Obtainium instead: this one can't bring in Google books.

Readync needs Android 8.0 or newer.

**Mihon on a tablet or another phone?** Get [`Readync-Send.apk`](https://github.com/PrithirajN/Readync/releases/download/send/Readync-Send.apk) there (its own release, [Send to Readync](https://github.com/PrithirajN/Readync/releases/tag/send)), then pair it with Readync on your phone: **Sync › Sources › Manga & comics › On another device**. It checks for its own updates.

> [!TIP]
> ☕ **Enjoying Readync?** It's free, with no ads and nothing locked, and it's made by one person.
> If it saves you time, [buy me a coffee](https://buymeacoffee.com/prithi) or [sponsor me on GitHub](https://github.com/sponsors/PrithirajN) to help keep it going.

## Updates

**Automatic:** install [Obtainium](https://github.com/ImranR98/Obtainium), then in Readync go to
**Sync → App update → Set up in Obtainium**. Obtainium tells you when a new version is out and
installs it.

**By hand:** download the newest `Readync.apk` from [Releases](https://github.com/PrithirajN/Readync/releases)
and install it over your current copy.

Either way, you stay signed in to all your trackers.

### The Play Books version

> [!IMPORTANT]
> **Google Books and Google Play Books work only in the Play Books version of Readync, and you get that version only through [Obtainium](https://github.com/ImranR98/Obtainium).**
> The normal `Readync.apk` can't bring in any Google books, and there's no Google sign-in to turn on.

Google doesn't tell other apps how far you are in a book, so Readync reads it from the Play Books app on your
phone. That takes a screen reader (it sees only the Play Books app) and, for audiobooks, Notification access.
In some countries Google Play Protect blocks apps with those permissions when they're downloaded in a browser,
so `Readync.apk` leaves them out.

**Get it**

1. Install [Obtainium](https://github.com/ImranR98/Obtainium/releases/latest) on your phone (`app-release.apk`, under Assets).
2. On the same phone, [set Obtainium up for the Play Books version](https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/%7B%22id%22%3A%22io.github.prithirajn.trackersync.lite%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2FPrithirajN%2FReadync%22%2C%22author%22%3A%22PrithirajN%22%2C%22name%22%3A%22Readync%22%2C%22preferredApkIndex%22%3A0%2C%22additionalSettings%22%3A%22%7B%5C%22includePrereleases%5C%22%3Atrue%2C%5C%22fallbackToOlderReleases%5C%22%3Atrue%2C%5C%22filterReleaseTitlesByRegEx%5C%22%3A%5C%22Play%20Books%5C%22%2C%5C%22apkFilterRegEx%5C%22%3A%5C%22PlayBooks%5C%22%2C%5C%22versionExtractionRegEx%5C%22%3A%5C%22%5B0-9.%5D%2B-playbooks%5C%22%7D%22%7D) and tap Continue.
   The same button is in Readync, under **Sync › Sources › Add a source › Google Books**. If Obtainium already has Readync, let it overwrite that entry.
3. In Obtainium, tap the download button beside Readync. The first time, Android asks whether Obtainium may install apps: turn on Allow from this source and go back.

It's the same app and installs over `Readync.apk`, so don't uninstall anything: your books, settings and sign-ins stay.

**Turn it on**

1. In Readync, open **Sync › Sources › Add a source**, tap Add next to Google Books, then Set up.
2. Turn on the screen reader; Readync shows each step.
3. Tap **Scan my library now** and leave the phone alone for about 20 seconds.
4. For audiobooks to the second, also turn on **Exact audiobook progress**.

**Good to know**

- Play Books has to be on the same phone, in English. What you read on another device comes in the next time you open Play Books on this one.
- Keep the Play Books library in **List view**: its grid views don't show how far you are, so Readync can't pick up progress from them between scans.
- Highlights and notes made in Play Books don't come in.
- Not using Play Books? Stay with `Readync.apk`; everything else is the same.

## Supported services

### Trackers

| Tracker | Progress | Highlights | Rating & review | Reading dates |
| --- | :---: | :---: | :---: | :---: |
| Hardcover | ✅ | ✅ | ✅ | ✅ |
| Goodreads | ✅ | optional | ✅ | ✅ |
| StoryGraph | ✅ | ✅ (journal) | ✅ | ✅ |
| Fable | ✅ | optional | ✅ | ✅ |
| Pagebound | ✅ | optional | ✅ | ✅ |
| Seekquel | ✅ (and your reading time and pages, day by day) | ✅ | rating | source of dates |
| Embertale (beta) | ✅ (and your reading time, as a KOReader device) | — | rating | — |
| LibraryThing | — (it has none) | — | ✅ | ✅ (a reread gets its own dates) |
| Literal | both ways | both ways (moments) | ✅ (half stars) | — |
| BookWyrm | both ways | both ways (quotes) | ✅ | ✅ |
| Open Library | — (it has none) | your private note | stars | ✅ (Stopped Reading for books you didn't finish) |
| Kitsu | both ways (by chapter) | — | ✅ (out of 20) | — |
| NeoDB | ✅ | — | ✅ (stars and your comment; a long review as a NeoDB review) | ✅ |
| Popfeed (Bluesky) | ✅ | — | ✅ (a Popfeed review) | ✅ |
| Understory (beta) | ✅ (as a percentage) | — | ✅ | ✅ |
| Oku (beta) | your shelf (Oku has no progress) | ✅ (on the book, public) | recommend yes/no, and your review | — |
| MangaUpdates | ✅ (the chapter you've reached, on your Reading list) | — | — | — |

### Where your reading comes from

| Source | Progress | Highlights | How it connects |
| --- | :---: | :---: | --- |
| CrossPoint Sync | ✅ | ✅ | Your CrossPoint Sync account |
| KOReader (KOSync) | ✅ | — | KOReader's own KOSync server or a self-hosted one |
| KOReader on the same phone | — | ✅ | Its own files, no plugin needed |
| KOReader through its Calibre connection | — | ✅ | Kindle, Kobo, PocketBook, Android; nothing installed, same Wi-Fi or hotspot |
| KOReader through its highlight export and Cloud sync | — | ✅ | Kindle, Kobo, PocketBook, Android; nothing installed, same Wi-Fi or hotspot; highlights, notes, status, reading time |
| KOReader elsewhere | ✅ (AnnotationSync) | ✅ | Over Wi-Fi through KOReader's own SSH server (no plugin), or the HighlightSync or AnnotationSync plugin on Koofr or any WebDAV |
| Moon+ Reader | ✅ | ✅ | Its WebDAV sync (a free Koofr account works), read only |
| Librera | ✅ | — | Its sync folder (Google Drive or another sync app keeps it current), read only |
| Physical books | ✅ | ✅ | A photo of the page (page number and highlighted passage), barcode to add |
| Reading timer | ✅ | — | Pages and minutes from a timed session |
| MyAnimeList | ✅ (manga, both ways) | — | Your manga list read in, chapters you read sent back; MAL needs your own free API client ID |
| AniList | ✅ (manga, by chapter) | — | Your AniList list read in: Mihon on any device sends each chapter to AniList, and Readync picks it up from there |
| Mihon on this phone | ✅ (manga and comics) | — | A backup shared to Readync, or its backup folder |
| Mihon on another device | ✅ (manga and comics) | — | The small Send to Readync app there (or readync.github.io/send), paired once with a QR code |

### Reading apps and servers

| Service | Your place | Highlights | Other |
| --- | :---: | :---: | --- |
| Google Play Books | both ways, sent when you tap Send | — | **Only in the [Play Books version](#the-play-books-version), through Obtainium.** Reads the Play Books app on this phone (screen reader; audiobooks to the second with Notification access) |
| Audiobookshelf | both ways | — | Ebook and audiobook kept in line, exact to the sentence |
| Jellyfin | both ways | — | Ebook and audiobook kept in line |
| Emby | both ways | — | Same as Jellyfin (beta) |
| BookFusion | both ways | — | Opens at your exact place |
| BookOrbit | both ways | ✅ | Ebooks and audiobooks, matched to the sentence where there's a read-along file; highlights at their exact spot; page bookmarks both ways, deletions too; Paused and Stopped show as On hold and Abandoned; sign in with a Read and write API key (3.8+) |
| Readest | both ways | both ways | Your exact place from CrossPoint and KOReader books, and where you stopped listening to the audiobook (Audiobookshelf, Jellyfin), into the copy in your Readest Cloud library; another edition there is placed by the words at your spot. Highlights at their exact spot; yours made in Readest come back. Books you read only in Readest come in from your Readest Cloud library (turn on "Send my Readest reading to other trackers") with their place, status and highlights, and go on to your other trackers |
| Kavita | both ways | both ways (with your notes) | Bookmarks both ways, deletions too; matched by the file itself, no title guessing; sign in with an API key |
| Komga | both ways (to the chapter) | — | Through Komga's KOReader sync (1.23+); needs the KOReader Sync role |
| Grimmory / BookLore | both ways | — | Through Grimmory's (or BookLore's) KOReader sync; the KOReader username and password made there |
| calibre | both ways | both ways | Its own Content server on your network. Also bookmarks, status, dates, rating, review and reading time, through your library's columns; waits quietly while calibre is closed |
| Calibre-Web | both ways | — | Through Calibre-Web Automated's KOReader sync (3.1+); your own Calibre-Web sign-in |
| Stump | both ways | — | Through Stump's KOReader sync; an API key made in Stump |
| Kobo | brought in; your exact place goes back when Readync has the same edition's EPUB (as Kobo keeps places, to the sentence) | brought in (Kobo store books) | Your Kobo account's reading states, signed in with a code at kobo.com/activate; the e-reader and app pick it up when they sync. Without an exact place, Kobo's own is left alone |
| Kobo e-reader (its library file) | read only | ✅ (with your notes) | Every book on the Kobo, ones you copied on yourself too (which Kobo's account never sees), with how far you are, finished books and highlights; the Kobo plugged into the phone by cable, a sync app's folder (Syncthing on the Kobo), or over Wi-Fi from an SSH server on the Kobo itself (NiLuJe's tools, no KOReader needed); the file is only read |
| PocketBook Cloud | read only | — | Where you are on your PocketBook e-reader and app |
| Plex audiobooks | both ways | — | Audiobooks in a Plex music library (Prologue, Plexamp); signed in with a code at plex.tv/link |
| Storytel | both ways | — | Your Storytel bookshelf's audiobooks (beta: Storytel has no public API) |
| hoopla | read only | ✅ (with your notes) | What you've borrowed from your library's hoopla, ebooks and audiobooks; sign in on hoopla's own page (your password is never seen or kept) |
| Everand | read only | ✅ | Your Saved list and reading history, with which you've finished; sign in on everand.com (your password is never seen or kept) |
| Readwise Reader | both ways | ✅ | Your place at the right page of Reader's own copy; highlights on the book's document; finished books archived; an edit in Reader doesn't count as reading |
| Readwise Books | both ways (through reading sessions) | — | Your books there with their place, shelf, dates and rating come in; your shelf, dates, rating, review and CrossPoint's reading sessions go there, none twice (beta) |
| Storyteller | both ways | — | Your place in each book, read or listened, and To read / Reading / Read; a place goes there for CrossPoint books with their file on the phone; your Storyteller username and password (beta) |
| Spotify audiobooks | read only | — | Listening ahead moves the book; Resume in Spotify |
| Micro.blog | ✅ | ✅ | Currently reading and Finished reading shelves |

**Reading only in one of these?** Audiobookshelf, Jellyfin, Kavita, Komga, BookOrbit, Readest, Readwise Reader, Google Play Books (in the [Play Books version](#the-play-books-version), through Obtainium) and Spotify can also bring in the books you read or listen to only there (not on CrossPoint), with where you are and whether you've finished: turn on "Send my … reading to other trackers" on its page in Sync › Sources. Books you're reading go on to your other trackers once you confirm the matches; past ones come in held, until you pick them. Before an import you can see what would come in and leave some out (bring them back later); afterwards a short summary says what came in. A book read in two places under different titles can be matched by hand, and its history moves with it; likely duplicates are offered to merge or keep apart. Readest and BookOrbit bring those books' highlights and notes too.

### Highlight exports

| Service | What it gets |
| --- | --- |
| Readwise | Every highlight with your notes, page and date, for its daily review |
| Notion | A page per book: cover, highlights as quotes, notes in callouts. Or [the live bookshelf](#the-live-bookshelf), with all of your reading on one page. Or a reading table you already have, matched column by column |
| Obsidian | A Markdown note per book in a vault folder you pick, and [the live bookshelf](#the-live-bookshelf) over them if you like |
| Logseq | A page per book in your graph's pages folder, as an outline (anything you add is kept) |
| AnkiDroid | A flashcard per highlight, in a deck per book with its cover; your note is the question, if you wrote one (needs AnkiDroid on the phone) |
| Google Docs | A Doc per book in your Drive (uses the Google sign-in Readync is registered for, with the Docs API on) |
| Tana | A node per book in your Inbox (API token) |
| Zotero | Each book an item in your library, its highlights notes under it (API key) |
| Reflect | Each new highlight added to that day's daily note |
| Mem | A note per book |
| Roam | A page per book, each passage a block (API token) |
| Telegram · Discord | Each new highlight posted to a chat or channel of yours |
| Webhook | Your reading as JSON events with a token: progress, started and finished, ratings and reviews, new highlights. For Home Assistant, n8n, Node-RED, Zapier, Make or your own script |
| Files | All of them at once as Markdown, CSV or Kindle's “My Clippings.txt” |

### The live bookshelf

One page with all of your reading, in Notion or in Obsidian (or both), kept up to date after each sync. Pick a look, Print shop, Midnight library or Garden shelf; they show the same things, and you can change it later.

<p align="center"><img src="assets/notion/live.gif" alt="You read, and the page in Notion and in Obsidian fills itself in; then the three looks" width="480"></p>

**In Notion** (easiest on a computer; a free account is enough):

1. In Readync, open **Sync › Sharing › Notion** and tap **Get the template** (or open [the template](https://readync.github.io/notion) here). Press **Duplicate** on the page that opens (the two squares, top right), and it's copied into your Notion. Wait until Notion says the template is ready, about a minute.
2. At [notion.so/my-integrations](https://www.notion.so/my-integrations), make a new connection with an API token, and copy the token.
3. On your copy: **⋯ › Connections**, and add that connection.
4. Copy the page's link, paste it with the token in Readync, and tap **Connect**. It starts filling in Print shop; **Change look** gives it another.

The sample books go out and yours come in. The first time, everything goes in at once: a few minutes for a small library, longer for a big one. A live alert shows how far it has got, with Stop, and you can leave the app meanwhile. Each book's page has its cover as the banner. Rename, move or restyle what you like, but leave the tables' names as they are until Readync has found them.

<table><tr>
<td width="50%" valign="top"><img src="assets/notion/page.png" alt="My Bookshelf in Notion, with sample books"><br><sub>The page</sub></td>
<td width="50%" valign="top"><img src="assets/notion/book.png" alt="A book's page in Notion: its cover, progress, time read and reading log"><br><sub>A book's page, on its reading log</sub></td>
</tr></table>

**In Obsidian** (1.9 or later): under **Sync › Sharing › Obsidian**, choose a folder in your vault and pick a look. The page is called “My Bookshelf”, with a note for every book. Tap a shelf's name for its other views (to review, reading history, authors, series and more). Tick *up_next*, *this_month* or *read_again* in a book's properties to put it on those shelves.

<img src="assets/notion/obsidian.png" alt="My Bookshelf in Obsidian on a phone: the page, the reading log and charts, goals and highlights" width="100%">

It goes one way: what you change there doesn't come back to Readync, so change a rating or your progress in Readync. What only you fill in, like up next, challenges and your own notes, is left alone, and what you delete stays deleted. If you edit something Readync fills in, your change is written over the next time that book changes.

<details>
<summary><b>Web novels, sharing, importing, catalogs and price tracking</b></summary>

### Web novels and fan fiction

| Site | Linked from your EPUB | New-chapter alerts |
| --- | :---: | --- |
| Royal Road | ✅ | every few hours |
| Scribble Hub | ✅ | every few hours |
| Webtoon | ✅ | every few hours (new episodes) |
| Archive of Our Own (AO3) | ✅ | daily |
| Wattpad | ✅ | daily |
| …and more | ✅ | daily |

### Sharing

| Service | How |
| --- | --- |
| Threads | Post in a tap, or let a book's new highlights go up after each sync (off until you turn it on) |
| X | Opens the X app with the picture or video and words filled in; you post it |
| Bluesky · Mastodon | What goes up on Threads goes up there too, same words and pictures |
| Any app | Share or save the picture or video |

### Importing your history

| Source | What comes in |
| --- | --- |
| Goodreads export | Books, dates, ratings, reviews |
| StoryGraph export | Books, dates, ratings, reviews |
| Hardcover (export or direct) | Books, dates, ratings, reviews, quotes as highlights, progress updates by day |
| Seekquel (direct) | Books, dates, ratings; with your Seekquel account signed in, also reviews, your notebook's highlights and pages and minutes for each day from your reading logs |
| KOReader statistics | Pages and minutes for each day |

CrossPoint books also get their reading days from crosspoint-sync's own history (pages and reading time for each day, as far back as the server has them), by themselves every few hours. Days brought in count toward your streak, the reading-days grid, the week and Wrapped, and every day is kept.

### Catalogs (OPDS)

| Works with | |
| --- | --- |
| Calibre-Web, Calibre's content server, COPS | OPDS 1 |
| Kavita, Komga, Stump | OPDS 1 and 2 |
| Project Gutenberg and other public catalogs | OPDS 1 and 2 |

All of them searched at once, with downloads into Downloads, and copies for quotes kept inside the app.

### Price tracking

| Store | Formats |
| --- | --- |
| Your country's Amazon (.in, .com, .co.uk, .ca, .com.au, .de, .fr, .es, .it, .nl, .co.jp, .sg, .ae, .com.br, .com.mx) | Print and Kindle edition prices |
| Waterstones (UK) | Print, by ISBN |
| Blackwell's (US, UK and euro countries) | Print, by ISBN, in your money |
| Bookswagon (India) | Print |
| Atlantic Books (India) | Print |
| Crossword (India) | Print |
| Champaca (India) | Print |
| Kitabay (India) | Print (mostly used) |
| Boichitro (Bengali books) | Print, for books in Bengali (or by ISBN, or a Boichitro page you share) |
| Any other bookshop (Flipkart, Sapna Online, Ubuy…) | The page you share, read from the price it gives search engines |

</details>

## FAQ

<details>
<summary><b>Can Readync send my reading to my own webhook?</b></summary>

Yes: Sync › Export highlights › Webhook (it sends more than highlights). Paste the address and, if your endpoint wants one, a token. It goes as `Authorization: Bearer <token>`, or in a header you name (`X-Api-Key` and so on). Pick what's sent: progress, started/finished/paused/didn't finish, ratings and reviews, new highlights. It starts from when you connect it; **Send everything again** sends what's already there.

Each event is one POST of JSON:

```json
{
  "type": "book.progress",
  "id": "progress:…",
  "occurred_at": "2026-12-12T14:05:00Z",
  "schema": 1,
  "app": { "name": "Readync", "version": "4.88.0" },
  "book": { "id": "…", "title": "Middlemarch", "author": "George Eliot", "isbn": null, "pages": 880,
            "status": "reading", "percent": 34, "page": 299, "started": "2026-11-30", "finished": null, "rating": null },
  "data": { "percent": 34, "previous_percent": 31, "page": 299 }
}
```

Types: `book.progress`, `book.status` (`data.from`, `data.to`), `book.review` (`data.rating`, `data.review`), `highlight.created` (`data.text`, `note`, `chapter`, `page`, `percent`) and `webhook.test`. Headers: `X-Readync-Event`, `X-Readync-Delivery` (the same id on a retry), `X-Readync-Timestamp`, and with a token `X-Readync-Signature: sha256=<hex HMAC-SHA256 of "timestamp.body", keyed by the token>`. Anything but a 2xx is tried again next sync, in order; `410 Gone` turns the webhook off.
</details>

<details>
<summary><b>How do I sync my e-reader with Goodreads or StoryGraph?</b></summary>

Install Readync, sign in with your CrossPoint Sync account and link Goodreads or StoryGraph
under Sync. Your progress then updates on its own as you read.
</details>

<details>
<summary><b>Is Readync free?</b></summary>

Yes. There are no ads, no subscription and nothing locked behind a paywall.
</details>

<details>
<summary><b>Where are my passwords kept?</b></summary>

On your phone. Readync talks to each tracker directly from your phone, and only keeps the session
token it needs.
</details>

<details>
<summary><b>Does it work with KOReader?</b></summary>

Yes. Add a KOSync server (KOReader's own, or a self-hosted one) under Sync, alongside your CrossPoint Sync account.
Its highlights, notes and bookmarks come in from its own files (and its place in each book through AnnotationSync): on the same phone, over your Wi-Fi from a Kindle, Kobo or PocketBook (switch on KOReader's SSH server; no plugin), or through the HighlightSync / AnnotationSync plugins on WebDAV. Your CrossPoint highlights and bookmarks can go to KOReader the same ways.
</details>

<details>
<summary><b>How do bookmarks go between a CrossPoint device and KOReader?</b></summary>

- The device sends a book's bookmarks when it syncs that book (Sync in the reader menu, or Sync On Sleep). Readync reads them for the books you read lately (or one book, with **Check again** on its Bookmarks tab); the first time for a book it reads them all.
- With "every new bookmark highlights its page" on, only bookmarks made after you switched it on become highlights.
- To KOReader through AnnotationSync, they're added to the book's AnnotationSync file on your storage (a copy of the file as it was is kept beside it), and KOReader takes them in when AnnotationSync syncs the open book. If the book has no AnnotationSync file yet, they wait until you've synced that book in KOReader once. Readync never makes the file itself, because it's named after KOReader's ID for its own copy of the book.
- Over Wi-Fi with no plugin, no such file is needed: KOReader takes them in the next time the book is opened.
- KOReader's bookmarks go to the device too (with "Also add them to CrossPoint"); the device finds the page in its own file.
- Each bookmark goes once, a page that already has a bookmark on the other side isn't marked twice, and one deleted on the device is deleted in KOReader too (through AnnotationSync). Both directions need the book's EPUB in Readync, the same edition on both readers.
- Kavita keeps bookmarks too: your CrossPoint bookmarks go to Kavita and Kavita's come to the device, each once, and one deleted on either side is deleted on the other.
</details>

<details>
<summary><b>My KOReader progress or highlights aren't coming in. What can I check?</b></summary>

- With AnnotationSync or HighlightSync, make sure the plugin syncs to the same WebDAV account you gave Readync (Koofr needs an app password, not your account password), and that KOReader was online when it synced.
- Tap **Check now** on Sync › KOReader highlights: every file is read again, whatever date your storage gives it. Readync also does that by itself every 6 hours, and if it finds a change your storage didn't report, the KOReader light turns yellow and every file is read on each sync for a week.
- A book you started recently with "Use filename instead of hash" off in AnnotationSync may have no title Readync can read until it has a highlight; turning that option on names it.
- Still stuck? **Sync › Log › Share diagnostics** has a KOReader section with the files Readync sees and their dates.
</details>

<details>
<summary><b>How do I move Readync to a new phone?</b></summary>

Turn on **Backups on a schedule** (Sync › Backup & import) with a password, and keep them in Google Drive, on WebDAV or in a folder you copy over. On the new phone, pick **Restore a backup** on the welcome screen (or Sync › Backup & import › Bring one back), find the backup, type the password, and Readync starts again exactly where the old phone was, signed in to everything. If you keep Readync on both phones, only one sends to your trackers.
</details>

<details>
<summary><b>Does it work outside India?</b></summary>

Yes. Syncing works anywhere. The price tracker follows the country you buy books in (Discover › Deals › Shops in…): its Amazon, plus Waterstones and Blackwell's in the UK and Blackwell's in the US and euro countries, in that country's money.
</details>

<details>
<summary><b>Does it work with Moon+ Reader?</b></summary>

Yes. Turn on Moon+ Reader's sync to WebDAV (a free Koofr account works), then connect the same account in Readync under Sync › Moon+ Reader. The app has a step-by-step guide. Readync only reads Moon+ Reader's sync files; it never changes anything there.
</details>

<details>
<summary><b>Can I track physical books?</b></summary>

Yes. Add the book (or scan its barcode), say whether you're reading it in print, as an ebook or as an
audiobook, then snap a photo of the page you're on or type the page number or a percentage. The
update goes to all your trackers, and trackers that keep a format get yours.
</details>

## Source code

This repository has the app's code, so you can read it, learn from it and build your own copy. To be
upfront: **it isn't the complete code of the official app.**

**The official APK (in Releases) is built from a private repository**, from this same code plus parts
that aren't published here:

- **Your collection**: the books you own, what they're worth, the gaps in your series, your bookcases
  drawn, and a book lifted off the shelf in 3D. In this code it's an empty stand-in, so its card and
  page don't show.

There are also connections that **aren't in the official APK or here**: Kindle, Libby and Audible.
They're only in the developer's own copy. Here they're empty stand-ins, so the code builds the same.

So if you build this repository yourself, you get a working Readync without Your collection. If you want
that too, use the official APK. It's free.

The **Book photo studio**, which turns your highlights into photos of real-looking books, used to be left
out as well. Since 5.30.24 its code is here: `app/src/main/java/ui/studio/`.

The stand-ins are in `app/src/stubs/`. When `app/src/private/` exists (only in the private repository),
the build uses the real parts instead.

### Build it yourself

You need JDK 17 and the Android SDK (Android Studio installs both).

```
./gradlew assembleLiteDebug
```

The APK is in `app/build/outputs/apk/lite/debug/`. It's signed with Android's debug key, so it won't
install over the official app (or the other way round): uninstall one before installing the other.

## A note on the trackers

Hardcover, Seekquel, Literal, Open Library and MyAnimeList have APIs. Goodreads, StoryGraph, Fable, Pagebound and BookWyrm don't, so
Readync talks to them the way their own websites and apps do, using your sign-in, from your phone. Google Play Books is
read from its app's screen, only in the Play Books version.
That can break when they change things, and it's up to you to use it within their terms. Readync
isn't affiliated with any of these services.

## Support

<p align="center">
  <a href="https://buymeacoffee.com/prithi"><img alt="Buy me a coffee" src="https://img.shields.io/badge/Buy%20me%20a%20coffee-%E2%98%95-FFDD00?style=for-the-badge&logo=buymeacoffee&logoColor=black"></a>
  <a href="https://github.com/sponsors/PrithirajN"><img alt="Sponsor on GitHub" src="https://img.shields.io/badge/Sponsor-on%20GitHub-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white"></a>
</p>

Readync is free, with no ads and nothing locked. If it's useful to you, you can
[buy me a coffee](https://buymeacoffee.com/prithi) ☕ or [sponsor me on GitHub](https://github.com/sponsors/PrithirajN) 💖. It doesn't unlock anything; it just helps keep the app going.

If something won't sync, **Sync › Log › Share diagnostics** makes a file to send with your report (never your passwords or sign-ins).

## Licence

The code here is under the [MIT licence](LICENSE). Fonts, icons and code by others keep their own
licences, listed in [`licenses/`](licenses/). Some of the request handling is based on
[ShelfSync](licenses/shelfsync-LICENSE.txt) (MIT). Pages in other scripts are read by [Tesseract](licenses/Tesseract-LICENSE.txt) (Apache 2.0) with [Leptonica](licenses/Leptonica-LICENSE.txt) (BSD).

---

<p align="center"><sub>Readync · Goodreads sync · StoryGraph sync · Hardcover sync · e-reader reading tracker for Android</sub></p>
