# Milestone log

Results of each milestone as built and tested. Devices: Android 16 emulator (x86_64 phone, 1080×2400) and BlueStacks (Android 16, x86_64, 1920×1080 windowed).

## M0: engine spikes (2026-10-31)

**PDFium**
- Prebuilt `chromium/8100` plus our JNI bridge.
- All test PDFs open in 150–410 ms and render correctly.

**LibreOfficeKit (x86_64)**
- Built from Collabora's monorepo in WSL2 (`native/lok/`). The engine takes about 3 h on 12 cores; the front-end/Android layer about 11 min.
- **Opening** a docx works with the device in airplane mode: about 1.9 s, about 290 MB PSS.
- **Edit and save:** typing in edit mode followed by `.uno:Save` (22 ms) wrote back to the original MediaStore file. The marker was present, the paragraph count unchanged, and the non-space characters differed by exactly the typed text.
- **No PDFium clash:** the engine was built with `--disable-pdfimport --disable-pdfium` and exports no `FPDF*` symbols.

**Problems found**
- **Size.** `liblo-native-code.so` was 204 MB stripped (76 MB gzip), and the upstream test APK 262 MB. Slimming results (x86_64, all stripped):

  | Step | Library | gzip |
  |---|---|---|
  | M0 baseline | 204 MB | 76 MB |
  | Feature disables (DB, scripting, Java, avmedia, CoinMP, ZXing, galleries, templates, dictionaries) | 192 MB | — |
  | `-Os` passed to make (`.text` 86 → 74 MB) | 180 MB | 67 MB |
  | RELR relocations (`.rela.dyn` 21 → 0.4 MB) | **158 MB** | **65 MB** |

  LTO is not usable (it adds a GCC-only linker flag that NDK clang rejects). RELR needed a second change: the final library link in `android/Bootstrap/Makefile.shared` ignores `LDFLAGS`, so `build-engine.sh` adds the flag to that line in the build tree. The 33 MB ICU data file is the next candidate (see architecture §10).
- **Process kill on close.** Confirmed in M4: on Android, closing a document ends LibreOffice's main loop and the process exits (status 0), whether the close comes from `BYE` or from loading the next document. See architecture §10.1.
- **Offline message.** The front-end briefly showed "The server has been disconnected" while offline, then recovered. To be suppressed in M4.
- **Test input.** `adb input text` does not reach the WebView's text input; key events do. This affects automated tests only.

## M1: app shell
Built, then device-tested on the emulator:
- Tabs, switcher and home screen.
- SAF open and safe save, including the external-change conflict prompt.
- Recovery copies and restore after the process is killed.
- No permissions (enforced at build time).

Known limitation: the same file opened through two different providers gives two tabs.

## M2: text and Markdown (merged a9a4c51)
- Encoding, BOM and line endings preserved byte-exactly: UTF-16LE, Latin-1, CR, CRLF.
- Large-file read-only mode (5 MB tested) and first/last 4 MB views for files over 50 MB.
- Find and replace, a Markdown preview locked down with no JS and no network, CSV table view, JSON format.
- 25 JVM tests.

## M3: PDF (merged a67f59e)
- Zoom with sharp re-render, thumbnails, search, and a password prompt.
- AcroForm text, checkbox and choice fields.
- Flat-form text and marks.
- Signatures: drawn or imported, stored on device, flattened by default or kept as a /Stamp annotation.
- Save as new file by default for signed documents; incremental save only after a classic xref table.
- Independently re-verified with pypdf: field values present; a flattened signature lives in page content; annotation-only adds exactly one /Stamp; the original is untouched.
- 21 JVM tests.
- Gaps:
  - no undo for form or mark edits
  - flattened text is Latin-only (Helvetica)
  - photo import untested on a device
- Cross-model review (Gemini 3.8 Flash) of `pdf_jni.cpp`, findings checked against the code:
  - **Fixed:** a page-cache teardown that could hand a freed page to form callbacks; an unchecked bitmap wrap in `renderPage`; unchecked JNI allocations (`NewFloatArray`, `GetStringChars`); an ignored second-read result in `ReadWide`.
  - **Rejected:** the `pageSize` array-length "issue" (the internal caller always passes a size-2 array).
  - **Known risk:** form callbacks that load more than 4 other pages could evict the caller's cached page. Unlikely; revisit if form-heavy PDFs misbehave.

## M4: Word, Excel and PowerPoint (branch m4-office)
The engine runs in its own `:office` process and draws into the app's tab (architecture §10.1). Tested on BlueStacks and the phone emulator:
- **Opens and renders:** docx, a docx template with 52 content controls, xlsx (both sheets, formulas), a 16 MB pptx with sections, legacy .doc and .ppt. 10 tabs across all engines at once.
- **Editing:** touch, the hardware keyboard and the on-screen keyboard reach the page; edits mark the tab unsaved.
- **Save round trips:**
  - docx: paragraph count unchanged (37) and the edit present; the only other difference is apostrophes written as `&apos;`, which is the same text.
  - xlsx: the edited cell present, both sheets and all three formulas kept (the engine adds `aca="false"` to formulas).
- **Tab switching:**
  - Office to PDF and back keeps the same engine process and page state.
  - Office to Office starts a new engine process in about 2 s.
  - An unsaved spreadsheet edit survived an Office-to-Office switch (recovery copy) and a full app restart (restored banner).
- **Bugs found and fixed during testing:**
  - The surface sat below our window, so input never reached the page.
  - The native `SAVE` notice was mistaken for a save request, which looped.
  - Saving an unmodified document failed in the engine.
- **Known gaps:**
  - The CV template refuses edits ("write-protected content"); its form-filling restrictions still need checking.
  - Print, export (PDF and others) and links are ignored.
  - Clipboard is internal to the document only.
  - On the phone the page zooms in after entering edit mode.
  - The first open after install unpacks engine files (about 2.7 s on the emulator).
  - ~~arm64 has no engine build yet~~ (built in M5).
- 18 new JVM tests (socket framing, engine messages), written by Gemini 3.8 Flash and reviewed; 64 in total.

## M5: polish (in progress)
Tested on the phone emulator (Android 16, 1080×2400) unless noted.
- **Memory pressure and recreation:**
  - Activity destroyed and recreated ("Don't keep activities"): the Office tab re-attaches with its edit state.
  - Rotation: re-laid out, edit state kept.
  - Background memory trim with a hidden dirty Office tab: the tab is checkpointed and its engine process ended; the edit is back when the tab is reopened.
  - Engine process killed while visible: the app keeps running and shows "The Office engine stopped unexpectedly" with **Reload**, which reopens from the recovery copy.
- **Fixed:** the engine surface sits above our window, so progress and error messages were hidden under it. The surface now stays transparent while loading and is removed on failure.
- **Dark mode:** the app and Markdown preview already followed the system theme. Office pages now also switch live (front-end toolbar and document) when the theme changes.
- **Large files:** 16 MB pptx, 15 MB PDF, 11 MB docx with images (engine process about 334 MB PSS, app about 70 MB), text files over 5 MB (M2). All open and scroll.
- **CV template:** its "filling in forms only" protection works as in Word (only the fields are editable), and filled fields save with protection intact (52 fields, 74 paragraphs, 3 tables). **Engine gap:** a filled field stays marked "showing placeholder" with the grey placeholder style, so Word may show the typed text greyed out.
- **Accessibility pass:**
  - Done by Gemini 3.8 Flash in its own worktree (UI files only), reviewed by Claude.
  - Buttons, tabs, list rows and toggles now announce their role and state.
  - The page, mark and signature-pad drawing surfaces have descriptions, and the ink colour dots meet the 48 dp touch target.
  - Rejected: a label on the Office surface, since it could hide the embedded page's own content from screen readers.
  - Kept small on purpose: the 22 dp mark resize handles.
- **arm64 engine:**
  - Built with the same slim configuration (`native/lok/build-all.sh arm64-v8a`, about 3 hours in WSL).
  - `liblo-native-code.so` is 160 MB (x86_64: 158 MB). The arm64 release APK is 228 MB uncompressed on disk, the x86_64 one 227 MB.
  - Installed with `--abi arm64-v8a` on the phone emulator (arm64 code runs there through translation): a restored docx tab opened and rendered in about 40 s. A real arm64 phone has not been tried yet.

## M6: everyday features and a public build (in progress)
Requested after M5: file search, find in documents, word counts, PDF highlights, more formats, an installable release.
- **File search:** the home screen filters open, recent and closed files by name (every word of the query must match); with no match it offers the system picker's own search. The tab switcher gets a filter from six tabs up. (First draft by Gemini 3.8 Flash, reviewed.)
- **Find in document**, from a Find button in the app bar for every kind of document:
  - Text and PDF: the existing find bars.
  - Office: a new find bar driving the front-end's own search service. Find-all highlights and counts matches; next/previous move the selection. Tested: "1 match" for a word in a docx, scrolled to and selected.
- **Word count**, from the app bar menu, with document and selection figures:
  - Text: live in the status line ("Ln, Col · N words · M chars", or "Selected: a of N words").
  - Word documents: a live line under the page from Writer's own count. With a selection, this engine reports only the selection, so the last document total is kept for the dialog. Selection counts in any Office document come from the engine's plain-text selection.
  - PDF: the whole document's text layer, and the selected text.
  - One shared word-counting rule (letters/digits joined by inner apostrophes, hyphens and digit separators; Chinese/Japanese characters count one each), with JVM tests.
- **PDF text selection and highlights:**
  - Long-press selects a word, dragging extends it; a bar shows the word count, Copy and four highlight colours.
  - Highlights are standard /Highlight annotations (quad points, colour, the text as /Contents), so other PDF viewers show them and they survive saving (checked in a saved file) and tab recovery. Tapping one offers Remove.
  - New PDFium bridge calls: page text, character at a point, text rectangles, add/list/remove highlight annotations.
- **More formats:**
  - Apple Pages, Numbers and Keynote open read-only through libetonyek, which the engine already built but did not link. `native/lok/enable-import-filters.py` registers the three filters and the link line gains libetonyek. Tested with the engine's own sample files: Pages and Numbers open with their content (BlueStacks); Keynote opens in the release build on the phone emulator (its one-slide sample renders blank, so fidelity is unchecked). The system file picker labels .key files as PGP keys, so the picker also offers that type. The engine grows by about 2 MB (x86_64 158.5 → 160.6 MB, arm64 160 → 162 MB).
  - Tried and dropped: WordPerfect, Works/Lotus, AbiWord, eBook (FB2 and others) and StarOffice import. They link and register the same way, and Visio (already in Collabora's build) works through the same framework, but these fail to load any document ("loadComponentFromURL returned an empty reference"); finding out why needs an engine build with logging.
  - Flat ODF (.fodt/.fods/.fodp) opens; more text extensions (code, subtitles, config files) open in the text editor.
- **Release build:** signed with a private release key kept outside the repository (`signing/`, git-ignored; release builds fall back to the debug key without it). Native libraries are now compressed in the APK. Release APKs: arm64 115 MB, x86_64 118 MB (were 228 MB). Checked on the release build (minified): launch, Keynote import, PDF text selection with word count.
- **Fixed:** opening a file from Home now brings its tab to the front (it used to stay on Home).
- **Name and icon:** the app is now **Libreon** ("Work freely"), app ID `dev.libreon.app`. The adaptive launcher icon (full colour, plus a monochrome layer for themed icons) is cut from the supplied artwork (`art/libreon-icons-sheet.png`) by `art/make_icons.py`, which only separates the art from its tile and centres it in the safe zone; checked under circle, squircle and square masks. First beta: `0.9.0-beta.1`.

## Beta 2: fixes from the first phone test (Galaxy S24 Ultra, Android 17)
- **PDFs would not open** ("PDFium error 2132311536"): the phone tags heap pointers in their top byte, so the document handle looked negative and was taken for an error code. Only PDFium's small error codes are errors now. The emulator does not tag pointers, so this needs checking on the phone.
- **Selecting text in Office documents:** the front-end selects on a double-tap, not a long-press. A long-press in view mode is now turned into a double-tap (tested: selects the word with handles), and a one-time tip explains it. In edit mode a long-press still opens the front-end's menu.
- **Blank Office page after editing and coming back:** not reproduced on the emulator. The engine process now reuses its display host when the same app window comes back, instead of moving the page into a new one each time, and reports a visible error with Reload if showing the page fails.
- **Back** from a document now goes to Home instead of leaving the app.
- **Close all tabs** and **Clear Home** (tabs, recent and recently closed), each confirmed first; **Discard changes** for a document with unsaved edits (reopens it as saved, in view mode).
- **Settings:** theme (follow system, light, dark), the tab bar on wide screens, version and licenses. Office pages follow the app theme; **Light pages** in a document's menu keeps that document light while the app is dark.
- **Home:** a header with the logo, name and caption, and the big logo at the end of the page.
- **Landscape:** a button in the top bar hides or shows the tab bar.
- **Slideshow button looked disabled:** an upstream bug: 16 dark-theme icons kept the light theme's dark grey. `package-lok.sh` now recolours them.
- Not reproduced again: "Invalid value" when filling cells in an Excel form (the same file worked on a retry).
- **Beta 3: badly formatted message dialogs** (e.g. "Font Disallows Editing"): the front-end shows the text as an inline label, so its top border repeated on every wrapped line, its margin applied only to the first, and the message's line breaks were lost. `package-lok.sh` now ships a `branding.css` (the page links one; upstream ships none) that lays it out as a block keeping the breaks. Checked with the reported presentation.
- **Beta 4: support and contributing.** A "buy me a coffee" banner at the very bottom of Settings (the only place the app asks for support) and a *Report a problem or suggest a feature* link to GitHub Issues. Both hand the link to the browser when tapped; the app itself still has no internet permission. CONTRIBUTING.md, issue forms (bug report, feature request) and a pull-request template explain how to report, suggest and send fixes.
- **Beta 5:**
  - **Blank Office page** (seen on the S24, then reproduced on the emulator: edit → tick → the top-left arrow): that arrow is Collabora's *close document* button in view mode. The page tore down its document view while the engine stayed open, leaving a blank page until restart. `branding.css` now hides the arrow in view mode (in edit mode it is the tick, which stays), and if the page ever closes itself anyway the app shows *The document view was closed* with **Reload** instead of a blank page.
  - **Icon:** the cream parts of the fox were semi-transparent in the cut-out, so they turned dark on dark backgrounds. All icons and the in-app logo now come from the supplied transparent artwork, `art/Libreon_HighRes_v1.png` (the themed one-colour icon still comes from the sheet).

## 0.9.5-beta.1: public beta feedback
Requests from the first public posts (GitHub milestone *0.9.5*), all checked on the phone emulator:
- **PowerPoint slide strip showed only some slides:** in a presentation with sections, the front-end puts each section's title bar in the strip as a full-width block, which wrapped the thumbnails onto hidden rows. `branding.css` keeps one row with a compact section label.
- **Office zoom:** zoom out, fit and zoom in buttons are added to the document page's own toolbar (no extra bar), using the front-end's zoom actions and themed icons.
- **Export and share as PDF:** the engine writes the PDF (`saveAs` to a file, the document is not changed); Share sends it to another app (the share sheet includes Print), Export saves it where the user picks.
- **Copy and paste with other apps:** the engine pastes from its own clipboard, which only holds copies made inside the document, and the WebView refuses the page's clipboard reads. Paste now hands the system clipboard (HTML or text) to the engine when it holds something copied elsewhere; a copy made inside the document still pastes with its formatting.
- **Share** any open document with its unsaved edits (a copy in the cache, through a FileProvider), and **full-screen reading** (bars hidden; back or the corner button exits).
- **PDF zoom:** 100% is now true size, as in other PDF viewers; zoom goes from 20% of fit-width (several pages on screen) to 1600% of true size, capped so a page stays under the 2^16-pixel layout limit; presets (fit width, fit page, 50–1600%).
- **PDF annotations:** underline and strike-out for selected text; freehand drawing, rectangles, ellipses and sticky notes. All are standard annotations whose appearance PDFium generates; tapping one selects it (a note shows its text) with Remove.
- **PDF page tools:** in the Pages grid, long-press to select pages, then rotate, move, extract to a new PDF or delete; Insert adds every page of another PDF. Page edits make the next save a full one.
- **Fixed:** the PDF page count was read once at open, so it went stale after page edits; opening a document that is already the active tab, from another app while Home shows, now brings it forward; the PDF selection bar scrolls when it doesn't fit.
- Every item in the ⋮ menu has an icon; the logo also sits at the end of Settings.

## 0.9.5-beta.2
- **"The server encountered a invalid error while parsing the tile command"** after zooming out in some presentations (seen on the S24; reproduced on the emulator with three .ppt files, only intermittently). The engine rejected a tile request made during the front-end's zoom animation. The zoom buttons now jump straight to the new level, and the app drops the engine's tile-rejection error instead of letting the page cover the document with a dialog (the page asks for the tile again).
- **Office zoom levels:** the middle zoom button shows the zoom (100% = true size, as in the PDF viewer) and opens Fit width, 50%, 100%, 150%, 200% and 400%. The controls wait for the page to finish setting up before they are added.

## 0.9.5-beta.3
- **Fit width didn't fill the width** in Word documents and presentations: the front-end's fit lands a zoom step low (a Word page at 40% was 901 px wide on a 1081 px screen, while 50% fills it exactly). Fit width now picks the largest zoom step at which the page fits the screen width (Word: 50%; presentations: 40% instead of 20%). Spreadsheets keep the front-end's own fit.

## 0.9.5-beta.4
- **Links in PDFs** open on tap. Link annotations (web, e-mail and in-document "go to page" links) are found with PDFium's `FPDFLink_GetLinkAtPoint`; addresses written as plain text ("www.…", "name@…") are found with `FPDFLink_LoadWebLinks`. Web and e-mail links ask first ("Open link?" / "Write an e-mail?", with Copy), then go to the browser or mail app; links to other files or apps are not followed. Tested on the emulator: a ServiceNow link opened in Chrome, a mailto: link opened Gmail.
- **Links in Office documents** open in the browser. The front-end's "External link → Open link" calls `window.open`, which does nothing in a WebView; the page now passes web, e-mail and phone links to the app (OPEN_LINK, 111), which hands them to another app. Tested on a .docx: the doi.org link opened in Chrome. Libreon still has no internet permission.

## 0.9.5-beta.5
- **Office documents no longer crash on Android 12** (issue #15). The page's surface reached the app through `Bundle.getParcelable(key, Class)`, which only exists on Android 13 and newer; on Android 12 it threw `NoSuchMethodError` in the app process as soon as an Office document opened, and because the tab was restored on the next start, the app crashed on every launch until its data was cleared. Now `BundleCompat`. Reproduced on an Android 12 emulator with 0.9.5-beta.4, then installed the fix over it without clearing data: the restored tab opened, no crash. Lint now reports no API-level problems.
- **The on-screen keyboard comes up in Office documents on phones that report a built-in keyboard** (issue #14). The page never asks for the on-screen keyboard when the app says a physical keyboard is attached, and the app decided that from `Configuration.keyboard` alone, which some devices (and the emulator) report as QWERTY with no keyboard connected. Now only an external, non-virtual, alphabetic keyboard (Bluetooth or USB) counts. Reproduced on the emulator: before, no keyboard however often the text was tapped; after, it comes up.
- **Reading mode is explained.** Office documents open for reading; tapping the page of an editable document before tapping the pencil button now says how to start typing, and the first-run tip mentions the pencil.
- **A too-old Android System WebView is explained** instead of leaving a blank page: the Office page needs WebView 98 or newer (class static blocks, `structuredClone`).

## 1.0.0 (first stable release)
- **Page numbers in Word documents.** The status line shows "Page 6 of 20" for the page filling most of the screen, next to the word count. The engine's own page number (`.uno:StatePageNumber`) follows the cursor, not scrolling, so the page works it out from Writer's page rectangles (`app.file.writer.pageRectangleList`) and the visible area (`activeLayout.viewedRectangle`), and reports changes to the app (PAGE, 113).
- **Long-press a toolbar button in an Office document to see what it does.** A small label names it without pressing it (the press, and the double-tap the app makes of a long-press while reading, are swallowed). Names come from the page's own hover tooltips, tidied (no keyboard shortcuts, sentence case), with our own wording for the buttons that have none or an unclear one, and per document type where one button differs (highlight colour in Word, cell colour in Excel). Checked on Word, Excel and PowerPoint: every toolbar button has a name. The first-run tip mentions it and shows once more.
- **Undo for PDF filling, signing and annotating.** Every change to a PDF (a filled field, accepted text, a check mark, a signature, a highlight or drawing, a page change) first keeps a full copy of the document, so Undo can go back step by step: up to 30 steps within 300 MB, fewer for big scans. Undoing accepted text, a mark or a signature brings it back selected, ready to move, edit or delete. The Undo button sits just before Annotate in the PDF toolbar.
- **Files opened from another app reopen from Recent** (issue #17). Apps that hand Libreon a file with "open with" or share usually allow only one-time access, so it couldn't be opened again from Recent ("re-pick to open"). Libreon now keeps its own copy of such files (refreshed when they are saved or closed), and Recent and Recently closed open the original if it's still readable, otherwise that copy, saying so; saving the copy asks where to save it. Copies are kept for the 20 most recent such files within 400 MB, and go with Clear Home. Tested on the emulator: opened a .docx from outside, closed it, restarted the app, and it reopened from Recent.
- **Save PDF pages as images** (issue #16): from ⋮ → *Save pages as images*, or for selected pages in Pages. JPEG or PNG at 150 or 300 dpi, saved to the gallery in Pictures/Libreon/<document name> (no permission needed) or shared straight away. Tested: all 75 pages of a PDF saved, and two selected pages shared.
- **New files** (issue #18). Home has a **New** button, also in the ⋮ menu: Word, OpenDocument text and RTF; Excel and OpenDocument spreadsheet; PowerPoint and OpenDocument presentation; plain text, Markdown and CSV; or an empty file with any name. The system picker asks where to save it, then it opens. Office files start from blank files written by the Office engine itself (`assets/templates`, creation dates removed), since an empty file is not a valid Office document for other apps.
- **Website** at <https://libreon.pages.dev> (Cloudflare Pages; the old GitHub Pages address forwards there), with posters, a privacy policy and a one-tap **Get it on Obtainium** button that picks the APK for the phone's chip.
- **No longer a beta**: the beta notes are gone from the README and the website.

## 1.0.1
- **"The server has been disconnected" after reading for a while** (Word, Excel and PowerPoint). The page talks to the engine through Collabora's proxy socket, whose watchdog closes the connection when four messages are waiting and nothing has arrived for 30 seconds. With the engine inside the app, nothing arrives while the user just reads; the first action after that (usually the pencil) queued a few messages at once, the watchdog fired, and editing was dead until the document was reopened. While the connection is healthy (fewer than four messages waiting) the app now keeps the watchdog's "last heard from" time fresh, so only a really stuck engine still trips it. Reproduced on the emulator with 1.0.0 (open a document, wait a minute, tap the pencil); fixed in 1.0.1 with the same steps.
- **Website:** the new promo video (24 s, made from real recordings of the app) replaces the old one and comes first in the posters strip.

## 1.1.0
The first round of feedback from the Google Play closed test.
- **Long-press selects text while editing** (issue #19). In Word documents and presentations a long-press on unselected text selects the word (as a double-tap does), and the menu (copy, cut, paste…) opens only with a long-press on selected text. The first two times a tap selects text, a tip at the top says so.
- **Save as no longer makes "file.docx (1)"** (issues #23, #29). The picker is given the file's real type, so a name clash becomes "name (1).docx", which other apps can open; when Android renames the file, the app says so.
- **The keyboard comes up in Office documents** (issue #27, like #14). When the page asks for the keyboard the app asks Android for it too, and a keyboard button at the start of the bottom toolbar forces it up, even when the phone reports a physical keyboard.
- **No crash when zooming far into a PDF** (issue #30). Zoom now stops where a page can still be laid out.
- **Screen readers** (issue #20): the Format, Insert and Comments buttons are named, menu rows can be found by touch, and focus lands on the pencil button.
- **PDF scroll handle** (issue #24): drag the handle on the right edge through long documents; it shows the page number while dragged.
- **Ten PDF pens** (issue #25) for drawing and shapes, each with its own colour and thickness, kept between sessions.
- **Speaker notes** (issue #26): a Notes button in presentations shows each slide's notes under the slides, to read in view mode and edit in edit mode. Empty notes say how to add them, and the pencil button moves above the panel.

## 1.1.1
- **Show all tips again** (Settings → Tips): brings back the one-time tips (the first-run tip and the text-selection tip), as on first use.
- **Your own fonts** (Settings → Fonts, issue #31): .ttf, .otf and .ttc files are checked (by their first bytes, so a renamed file or a web font is turned away with a reason) and copied to the engine profile's `user/fonts/imported`. The engine scans `user/fonts` and its subfolders each time it starts, and every document starts its own engine process, so fonts apply to the next document opened. The list shows each font's own full name, read from its name table. Tested on the emulator: two fonts added at once appeared in the editor's font list; a renamed presentation was refused; removing a font deletes its copy.
- **Keyboard on Android 13** (issue #27): the page is a window of the engine process embedded in the app's. Android 13 gives such a window focus only when the app focuses the view hosting it (tapping it does nothing; `EmbeddedWindow.receiveFocusFromTapOutside()` is false for app-hosted windows), and without focus every keyboard request is ignored. The app now focuses the surface when editing starts or the keyboard is wanted, unless one of its own text fields (the find bar) has focus. Android hands focus over only when the view's focus changes, so on Android 13 and older a surface that is already focused is unfocused and focused again. Tested on an Android 13 emulator: 1.1.0 shows the bug (cursor, no keyboard, typing lost, keyboard button does nothing); with the fix, tapping text, the keyboard button, the find bar and returning to the page all work.

## 1.1.2
- **No flicker while typing on Android 13** (issue #32, caused by the #27 fix in 1.1.1). The page asks for the keyboard many times while you type in a slide, and on Android 13 and older each request unfocused and refocused the surface, which took focus away from the page for a moment: the keyboard hid and came back, the slide layout switched between its keyboard and no-keyboard forms, and keystrokes in between were lost. The surface is now refocused only while the app's own window has window focus, which means the page doesn't (for example after the find bar). Tested on an Android 13 emulator with a presentation: on 1.1.1 the keyboard hid three times while typing one line and most letters were lost; with the fix it stayed up and every letter arrived. The keyboard button after hiding the keyboard, the find bar, and typing again after closing it all still work.
- **The keyboard works in Office documents on Android 12** (issue #33). Android 12 serves the on-screen keyboard only to the app's own process, and the document page runs in its own engine process, so every request for the keyboard was refused ("Ignoring showSoftInput" in the system log), whatever focus the page had; Android 13 added keyboard support for embedded windows, which is why the #27 fixes helped there but not here. On Android 12 an invisible view of the app's own (`KeyboardRelay`) now takes the keyboard while you edit and passes the typing on to the page: text, deletions, Enter and the arrow keys go to the document the way the page's own text box sends them, or into a text field of the page (such as its search box) when one is focused. A tap on the page starts the keyboard afresh, and capitals follow the context: on at the start of a paragraph or sentence, off after a tap mid-sentence. Android 13 and later, and phones with a physical keyboard, keep the page's own keyboard handling. Reproduced on an Android 12 emulator (Play image, WebView 159) with 1.1.1: no keyboard at all, as in the tester's recording. With the fix: the keyboard comes up in Word, Excel and PowerPoint; typing, backspace (also past what was typed before a tap), Enter, the keyboard button after Back, the page's search box, cell entry with Enter, and a slide title all work, and the keyboard stayed up through a whole line of typing.
- **No gap above the keyboard.** The app's content left room for the navigation bar twice while the keyboard was up (a blank strip the height of the navigation bar between the page and the keyboard).
- **Background colour behind added PDF text** (issue #11, the simpler alternative to editing text). Text placed with Fill → Add text has a Background button: none, white, six paper-like tints and the twelve pen colours, picked as for the pens. "Pick from the page" is an eyedropper: touch the page, drag to a colour under the magnifier and lift. It takes the colour of a few pixels together, so speckled scans give the shade of their paper. The colour covers what the page shows underneath; dragging the corner stretches it over longer old text. The added text turns white on dark colours so it stays readable. The old text is hidden, not removed: it can still be found and copied, and the picker says so. The action bar of a placed text, mark or signature now always stays on screen.
- **Resize PDF pages** (issue #34). Pages → More → Resize all pages, or Resize for selected pages: A3, A4, A5, Letter or Legal; each page's own orientation, portrait or landscape. The content is scaled to fit, keeps its proportions and is centred. Text stays text, and links, form fields, highlights and drawings move along. Pages already that size are left alone, content hidden by a crop stays hidden, and Undo takes it back. Pages painted with patterns or gradients are wrapped in a form object first, because PDFium rescales a page's patterns in place and pages often share them; the copies this needs are limited to 96 MB. Links and bookmarks that jump to a spot on a resized page still open the right page, but the spot is not adjusted. "Save all pages as images" moved into the same More menu. Tested on an Android 13 emulator with turned, cropped, offset and pattern-filled pages, a 39-page file and a real 12-slide deck.
- **Saving a PDF takes in what is still open.** Text being typed in a form field, added text, marks and signatures not yet confirmed with Done, and strokes being drawn are now written into the document by Save, Save as, sharing and exporting. Before, they were left out although the document showed as saved. They also count as unsaved changes, so Save is available and closing the tab asks first; text typed in a field is kept when you leave the document. The recovery copy now follows every PDF edit, not only the first after a save.
- **No more false "File changed elsewhere"** when saving twice in a row: Android can report the time of the app's own last save late. The warning now appears only when the file's contents really differ.

## 1.2.0

- **Smoother Office pages** (issue #38). Scrolling and zooming slides, sheets and documents redraws far more often. Four changes to the packaged front-end, applied by `native/lok/patch-front-end.py` when it is packaged: page tiles are kept in the form the browser draws fastest (they were converted again on every redraw); tiles are unpacked in up to four background workers, which a page opened from a file could not start before; drawing no longer waits for missing tiles while the page moves; and flicks take their speed from the last moments of the finger's movement. Measured on an Android 16 emulator slowed down four times, dragging through a 1,500-row, 26-column formatted sheet: one redraw 53 ms → 11 ms, typical gap between redraws while moving 168 ms → 28 ms. Slides with pictures: 47 ms → 6 ms and 125 ms → 62 ms. Typing in a cell and the slide show still work.
- **Office pages no longer work while idle.** The front-end's "Last saved" text, which this app never shows, restarted its timer without a delay: about 180 times a second for as long as a document was open. Processor use of an idle page on the emulator: 8.6% → 0.3%.
- **Office scrolling fixes.** A swipe that starts near the bottom or right edge scrolls the page (it was taken for a selection being dragged, and the page could then scroll on by itself). A new swipe no longer waits for the pictures of the last one.
- **Save pictures and tables from a document** (issue #37). More → Save pictures (PDF) or Save pictures and tables (Office) lists what the document holds; pick some or all, then Save or Share. Photos keep their original JPEG file; other PDF pictures become PNGs with their transparency; pictures repeated on many pages are listed once and those under 24 pixels are skipped. Tables in Word and PowerPoint files and every sheet of a spreadsheet are saved as CSV in Downloads/Libreon. Unsaved edits are included. Older formats (doc, ppt, xls) give their pictures through a PDF the engine writes. Not covered: tables in PDFs, which hold only text at positions, and tables in doc and ppt files.
- **Bars hide while scrolling** (issue #37). Scrolling down a PDF hides the app bar and the PDF toolbar, and in Word, Excel and PowerPoint files the app bar and tab bar; scrolling up brings them back. The toolbar stays while something is being searched for, placed or drawn, and the bars stay for screen readers. Settings → Reading turns it off. An Office page scrolls in the engine process, so it reports the user's own scrolling to the app; it is laid out once when the bars go and once when they are back, not on every frame between. While the keyboard is up the bars don't hide.
- **Slimmer bars in landscape** (from issue #39). On a phone held sideways the app bar is 48 dp high, the tab bar 40 dp with icons beside the names, and the PDF and text toolbars 40 dp: 128 dp in all instead of 184 for a PDF. The Office page's own zoom bar is 31 dp instead of 39 there, and the sheet tabs 31 instead of 41. Portrait and tablets are unchanged.
- **Exit full screen button moved** to the bottom left edge, in the row of an Office page's pencil button; in sheets just above the address box, and above the editing bar and the keyboard. At the top right it covered the OK button of the hints. It uses the strip beside the camera hole unless the hole is in that corner.
- **Saving a file another app opened for reading only** (issue #42). Files by Google, among others, gives Libreon no permission to write, so Save went to Save as without a word. It now says why and offers Replace original (pick the file once in the system picker, and later saves go straight to it) or Save as copy. If the picked file does not hold what was opened, Libreon asks before writing anything.
- **All text of the app is in translatable resources** (`strings_*.xml`), so the Play version can offer other languages. The GitHub version stays in English.

## Unreleased

- **Hold a picture in a PDF** to save, copy or share just that one (issue #37). A long press selects the word under the finger as before, or else the picture there, outlined, with a bar for Save, Copy and Share. Pictures inside groups and on turned pages work too.
- **Save pictures looks at the page on the screen first** (issue #37), the one in the middle, instead of reading a whole PDF that may hold thousands. "Look through all … pages" does the rest when asked.
- **Zooming slides stays on the same slide** (issue #43). Slides shown one below the other kept their scroll distance in pixels while everything else grew or shrank, so each step landed on another slide. The point under the fingers now stays put, or the middle of the screen for the zoom buttons (`patch-front-end.py`, patch 8).
- **Document passwords with spaces** at the start or end, or several in a row, are accepted (issue #45, found by @vadd98, whose PR #46 showed the cause). The password is a word in a command that is split at spaces, on its way from the page to the document broker and again to the engine; it now travels percent-encoded (`patch-front-end.py`, patch 9, and the new `patch-engine-source.py`, which `build-online.sh` runs).
- **Videos in presentations** (from issue #44). The engine was built without media support to save size, so videos were dropped while loading: nothing showed in their place, and saving the presentation removed them from the file. Media support is back (`build-engine.sh`; 0.13 MB more). A video shows its still picture, plays in the slide show when tapped, and is kept unchanged when saving; PowerPoint opens and plays the result. A 94 MB presentation with a 92 MB video opens with about 500 MB of memory used.
- **3D models** still show as a picture, and become one in the file when it is saved: the engine has no support for them.
- **The engine's leftovers are cleared.** Every document's engine process ends without tidying up, so its temporary folders stayed in the app's cache, and now a copy of each video would too. The next one removes them when it starts.
