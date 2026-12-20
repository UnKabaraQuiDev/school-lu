# School LU exam tools

Run these commands from `app/` with Maven and JDK 17 or newer. Choose one application profile per build. Each `package` command replaces `target/school-lu.jar` and sets its main class. Without an application profile, the JAR opens the graphical crop editor.

## Create crop directories and symbolic links for existing exams

[RemoveDuplicatedExamsMain](src/main/java/lu/kbra/school_lu/deduplicate/RemoveDuplicatedExamsMain.java) scans existing PDFs, creates missing crop directories, and replaces duplicate PDFs and their crop directories with relative symbolic links.

Preview the changes first. This is a dry run.

```sh
mvn -Premove-duplicated-exams package
java -jar target/school-lu.jar --exams-dir ../exams
```

The scan groups PDFs by SHA-256. It prefers a regular file over a link, then picks the first path alphabetically. For example, if `CA_MATH.pdf` and `CB_MATH.pdf` are identical regular files, it keeps `CA_MATH.pdf`, creates `CA_MATH/` if missing, and links both `CB_MATH.pdf` and `CB_MATH` to their respective counterparts.

**Review directory replacements before applying.** The tool replaces a duplicate's entire crop directory, including any unique annotations or images inside it. Save any work you want to keep first. For a broken PDF link, the tool checks the original parent folder for the same filename with the child’s language code, including combinations such as `VFRENCH-VGERMAN`. If it finds that regular PDF, it repairs the PDF and crop links. It warns and skips the repair when the exact target is missing or the child has a real crop directory. It leaves language disagreements on working links for review with `validate-exams`.

To apply the plan, run the same JAR with `--apply`. The filesystem must support symbolic links.

```sh
java -jar target/school-lu.jar --exams-dir ../exams --apply
```

You can also run the preview and apply steps directly through Maven.

```sh
mvn -Premove-duplicated-exams compile exec:java
mvn -Premove-duplicated-exams compile exec:java -Dexec.args="--apply"
```

To check links and language codes afterward without rebuilding the JAR, run the validator by class name.

```sh
java -cp target/school-lu.jar lu.kbra.school_lu.validate.ValidateExamsMain --exams-dir ../exams
```

## Application profiles

All applications accept `--help`. Paths are optional. From `app/`, `--exams-dir ../exams` selects the exam collection and `--repo-root ..` selects the repository containing it.

| Maven profile | Main class | Purpose | Options |
| --- | --- | --- | --- |
| `crop` (default) | `SwingMain` | Open the graphical PDF crop editor to mark exercises and edit tags. | `--exams-dir PATH` |
| `crop-headless` | `HeadlessMain` | Export exercise images from PDFs with an existing crop `index.csv`. | `--exams-dir PATH`, `--matcher GLOB`, `--workers N` |
| `categorizer` | `CategorizerMain` | Preview and categorize PDFs, copy them into section folders, or rename `VNONE` files in place. | `--source PATH`, `--destination PATH` |
| `extract-pdf-from-zips` | `ExtractPdfFromZipsMain` | Extract PDFs ending in `STATEMENT.pdf`, `CORRIGE.pdf`, or `ORAL.pdf` beside each ZIP. Report differing existing files without overwriting them. | `--exams-dir PATH` |
| `remove-duplicated-exams` | `RemoveDuplicatedExamsMain` | Create crop directories and link duplicate PDFs and crop folders. Defaults to a dry run. | `--exams-dir PATH`, `--apply` |
| `validate-exams` | `ValidateExamsMain` | Report conflicting exam dates, broken links and language mismatches between linked files or associated attachments and PDFs. Read-only. Exits with code 1 on errors. | `--exams-dir PATH` or `--repo-root PATH` |
| `index-exams` | `IndexExamsMain` | Rebuild `exams/db.csv` from PDFs and ZIPs, including link sources. | `--repo-root PATH` |
| `index-exercises` | `IndexExercisesMain` | Rebuild `exams/exercises.csv` from exercise crop indexes. | `--repo-root PATH` |
| `index-men.lu-exams` | `IndexMenLuExamsMain` | Read the MEN portal and write `men.lu/index.csv`. Requires network access. | `--repo-root PATH` |
| `download-men.lu-exams` | `DownloadMenLuExamsMain` | Download missing files from `men.lu/index.csv` into `men.lu/downloads/`. | `--repo-root PATH` |
| `sort-exercises` | `SortExercisesMain` | Sort exercise rows in individual `index.csv` files in place. | `--repo-root PATH` |

## Review OCR suggestions in the categorizer

Install Tesseract with English language data and make sure `tesseract` is on your `PATH`. Manual categorization works without it.

```sh
mvn -Pcategorizer compile exec:java -Dexec.args="--source ../men.lu/downloads --destination ../exams"
```

Use the search field above the document list to jump to a matching exam by filename or relative path. Separate search terms with spaces, press Enter to jump to the next match, and use Ctrl+F to focus the search field.

Loading a source scans the top 35% of the first page of each PDF in the background. The categorizer saves dates, section codes and their locations in the source folder’s `sorted.list` alongside copy checkmarks. It reuses results while file size and modification time match. You can edit fields and copy files during the scan. OCR suggestions never copy files automatically.

OCR scans multiple PDFs at once. By default it uses the processor count reported by Java minus two, with a minimum of one worker and a maximum of 12. For example, 12 available CPUs give 10 workers. To choose a different count, use `mvn -Pcategorizer -Dcategorizer.ocr.workers=8 compile exec:java` or pass `-Dcategorizer.ocr.workers=8` before `-jar` when running Java. Each worker uses a single Tesseract thread.

The year comes from the detected date. January and February map to `JANUARY`, May through July to `SUMMER`, and September to `SEPTEMBER`. When several dates appear, the categorizer prefers one matching the filename season. If they disagree, the filename season wins and the status bar flags the conflict. After scanning, the list follows exam year and session, with normal exams before `REP`, then `AJOU`, and dates ascending within each group. Undated files come last.

Blue outlines mark dates and orange outlines mark sections. Drag inside an outline to move it or drag its lower-right handle to resize it. To mark a missing field, choose **DATE** or **SECTIONS** below the preview and draw a box on any page. Click **Rerun OCR** to update that field. A failed match keeps the previous result. Check the suggested sections before copying, since each comma-separated code creates a destination.

### Record or correct an exam date

The optional **Date** field accepts `YYYY-MM-DD`. OCR suggests dates for undated PDFs. Copying saves the date in `exams/dates.csv`, whose columns are `Document` (path relative to `exams/`) and `Date`. Document and crop directory names omit the date.

Choose **Review dates** in the mode menu to review existing destination PDFs, starting with undated files. The Date field displays the stored or shared date, or stays empty when none is known. Compare it with the OCR result. Edit the date or rerun OCR on a date box, then use **Save date and next** (Ctrl+Enter) to update the CSV. **Next document** skips a file. Clearing a date removes that document's explicit record. The destination's `sorted.list` caches scans locally.

In **Review dates**, **Apply to all** saves dates for PDFs with completed scans and no recorded or shared date. Blank or invalid dates, unfinished scans and already dated files stay in the list. **Stop** finishes the current save and ends the run. Files and crop directories retain their names.

The indexer shares a unique date among statements, corrections and data attachments with the same section, subject, year, season, subtype, optional name and language. Oral exams share dates separately from written exams. If explicit dates disagree, the indexer keeps each recorded date and leaves missing dates blank. `validate-exams` reports the conflicting documents and dates.

## Generate the exam website

Run the full generator from `app/` with the Pages checkout in `../pages/`.

```sh
mvn -Pfill-exams compile exec:java
```

The generator reads `exams/db.csv` and `exams/exercises.csv` from the main checkout and fills the templates under `pages/exam-db/`. It generates detail pages for every indexed exam before building listings, including exams with original documents only. Alternatives match the section, subject, year, season, subtype and optional name. The shared documents table appears only when another section uses the documents. A full build also removes stale generated `index.html` files. Individual profiles leave other pages in place.

| Maven profile | Output under `exam-db/` |
| --- | --- |
| `fill-exams` | All page types and stale page cleanup |
| `fill-exam-exam` | Exercise images, documents and reuse tables in `SECTION/SUBJECT/YEAR/SEASON_SUBTYPE_PART/index.html` |
| `fill-exam-calendar` | Dated exams by day at `calendar/index.html` and `SECTION/calendar/index.html` |
| `fill-exam-coverage` | Availability matrix at `coverage/index.html` and per-section matrices at `SECTION/all/index.html` |
| `fill-exam-all` | Complete attachment listing in `all/index.html` |
| `fill-exam-index` | Section directory in `index.html` |
| `fill-exam-sections` | Subject directory in each section |
| `fill-exam-subjects` | Exams for each subject |
| `fill-exam-years` | Exams for each year within a subject |

All generator profiles accept `--pages-root PATH` for the checkout containing `exam-db/` and `--repo-root PATH` for the checkout containing `exams/`. By default the generator looks for the main checkout at `pages/data/`, then in the parent of the Pages checkout. In `exams/db.csv`, `Name` holds the optional part (for example `PART-A`) and `Language` holds the full code (for example `VFRENCH-VGERMAN`). An unnamed exam has an empty `Name`. Page paths, source keys and `exercises.csv` keep the combined part, such as `PART-A_VFRENCH-VGERMAN`.

After renaming files, rebuild both indexes with `mvn -Pindex-exams compile exec:java` and `mvn -Pindex-exercises compile exec:java` before generating pages locally. The `Date` column in `db.csv` is populated from `dates.csv`, including shared dates where available. Older indexes without this column still work. Dates appear in listings and exam headers. An exam template can position the date with `{{DATE}}`. The global and per-section calendars show a Monday-to-Sunday table for each month with dated exams. Each day lists its exams with links to the matching year listing. Attachments for the same exam and day share one entry. Undated exams remain in the listings.

From the Pages checkout with the main worktree at `data/`, run `bash .github/scripts/fill-exams.sh`. CI runs the equivalent command with tests enabled.

```sh
mvn -B -f data/app/pom.xml -Pfill-exams,tests test exec:java -Dexec.args="--pages-root . --repo-root data"
```

### Style and translate the site

The Pages checkout contains the HTML templates, the shared header and theme in `js/css.js`, and the English, French and German dictionaries in `i18n/` and `exam-db/i18n/`. Keep exam codes unchanged. The calendar template lives in `app/src/main/resources/` on main.

After changing styles or utility classes, run this command from the Pages checkout and include both the source and compiled stylesheet in the change.

```bash
npx --yes tailwindcss@3.4.17 -i css/site.css -o css/tailwind.css --minify
```

Tailwind scans the hand-written HTML, templates and JavaScript. Add utility classes emitted only by Java to the safelist in `tailwind.config.cjs`. The Pages workflow uses the generator on main, so publish generator changes before the matching Pages templates.

### Configure exam coverage

Edit `exam-db/requirements.properties` in the Pages checkout. `[SEASON]` lists the seasons where missing documents count as required. Subjects without a season entry keep the existing all-season behavior. `[DOCUMENT]` defines required document types; a key may include a document name after a period, which is matched against the optional name in exam filenames. The order of entries sets the row order.

```properties
[SEASON]
CI_FRANC=SUMMER,SEPTEMBER

[DOCUMENT]
DEFAULT=STATEMENT,CORRECTION
CI_FRANC.ANALYSE=STATEMENT,CORRECTION
CI_FRANC.DISSERTATION=STATEMENT
CI_FRANC=ORAL
```

Each available document has two links. The checkmark opens the exam page and the file icon opens the original PDF or archive. Language versions have separate link pairs. A cross means a required file is missing, and a blank cell means the season or document is optional there. `CORRECTION` is accepted as an alias for the existing solution file type. Optional types with at least one file still appear in the table.

Legacy unsectioned rules may use `.NORMAL`, `.REP` or `.AJOU` to override required types for a subtype. An empty list makes all files optional. The generator checks the subject and subtype first, then the default for that subtype, then the subject, then `DEFAULT`. By default, AJOU is optional. AJOU requirements are displayed on their own rows.

Run `mvn -Pfill-exam-coverage compile exec:java` to refresh just the coverage pages. The full build also regenerates them. The generator matches named rows against the optional name in the CSV and counts any indexed language for the same section, subject, year, season and subtype. STATEMENT files use the STATEMENT qualifier in the CSV. The File column places the optional name on the left and the document type on the right.

Each matrix shows years with indexed exams in its scope, newest first. Every year includes SUMMER and SEPTEMBER. JANUARY appears only when that year has at least one January exam in the matrix. Each season has NORMAL and REP columns. AJOU uses separate rows, with standard AJOU documents placed under NORMAL and named REP/AJOU documents under REP. Other seasons are ignored. A configured subject with no indexed attachments still gets rows.

## Build profiles

These profiles leave the selected application main class unchanged.

| Maven profile | Command | Purpose |
| --- | --- | --- |
| `tests` | `mvn -Ptests test` | Enable the JUnit tests, which Maven skips by default. Combine with an application profile using a comma, e.g. `mvn -Pcategorizer,tests package`. |
| `format` | `mvn -Pformat spotless:check` | Check Java formatting. Run `mvn -Pformat spotless:apply` to rewrite the sources. |
