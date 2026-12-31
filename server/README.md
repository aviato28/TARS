# Gargantua sync server

One Cloudflare Worker (`worker.js`), one D1 database (binding `DB`), one R2 bucket (binding `FILES`).
The app expects it at `https://gargantua.nbansal28.com`. Until it answers, the app works on its own.

## Deploy
1. Create a D1 database and run `schema.sql` on it.
2. Create an R2 bucket.
3. Upload `worker.js` as a module Worker with bindings `DB` and `FILES`.
4. Add the custom domain `gargantua.nbansal28.com`. No secrets or variables are needed.

Upgrading from 1.0.0: run `upgrade-1.1.sql` once on the existing database (it adds `devices.scope` and the `checks` table).
The Worker still works before that runs; devices are then treated as `all`.
Add an hourly cron trigger to the Worker (`0 * * * *`); it refreshes parcels and copies Been attachments.
Optional bindings: `BEEN_DB` (D1) and `BEEN_FILES` (R2) hold the Been app's trip attachments. Without both, that step does nothing.
The table and column names it reads are in the `BEEN` constant at the top of `worker.js`.

## Approve a device
The app's Settings shows a six-letter pairing code once the server answers. Then:

    UPDATE devices SET status = 'approved' WHERE code = 'ABCDEF' AND status = 'waiting';

Set `status = 'revoked'` to cut a device off.

A watch-only device (for example one that only manages the watch list) gets `scope = 'watch'`:

    UPDATE devices SET scope = 'watch' WHERE code = 'ABCDEF';

It may pull and push only `watch` items, search for watch titles, and fetch art. Everything else returns 403.

## Write content
Insert or update rows in `items` directly. Always set `updated_at` to now, in milliseconds:

    INSERT INTO items (id, kind, parent, ord, title, body, updated_at) VALUES (...)
    ON CONFLICT(id) DO UPDATE SET title = excluded.title, body = excluded.body, updated_at = excluded.updated_at;

To remove something, set `deleted = 1` and a new `updated_at`; don't delete the row.
Never write `seq`. Put files in R2 under a plain name (no slashes) and use that name in the body.

The first time the app pulls at least one `page`, it removes its starter content (ids beginning `seed-`)
that the server did not send. So send the whole set of pages the first time.

## Kinds and their body
| kind | parent | title | body |
|---|---|---|---|
| `headline` | | the line on Home | `{"until":"YYYY-MM-DD"}` optional |
| `coming` | | what it is | `{"date":"YYYY-MM-DD"}` |
| `today` | | the one thing | `{"sub":"..."}`; the app adds `not_today` |
| `page` | | page name | `{"sub","icon","subtitle","hero":"sunset","hero_file","tabs":[...]}` |
| `block` | page id | optional heading | `{"type",..., "tab"}`, see below |
| `journal` | | name of the day | `{"date","text","words","noticed"}` |
| `habit` | | | `{"date","name","done":true}` one row per habit per day; `ord` sets the order |
| `drop` | | first line or file name | from the app: `{"type","text","about","files":[{"name","mime"}]}` |
| `watch` | | title | `{"state":"todo|now|done","type":"movie|show","year","by","poster","imdb","tmdb","note","found":0|1|2}`; may have `"ask":"removed"` |
| `book` | | title | `{"state":"todo|now|done","type":"book","year","by","poster","note","found":0|1|2}` |
| `pill` | | | title is the name; `ord` sets the order |
| `dose` | | | id `dose-YYYY-MM-DD`, body `{"taken":{pillId: ms}}` |
| `mood` | | | id `mood-YYYY-MM-DD`, body `{"date","n":1-5}` |
| `link` | | | `{"trip":"<id>","page":"<page id>","tab"}`: the server adds that trip's PDFs as blocks |

Block types: `heading` `{text}`, `text` `{text}`, `picture` `{file, caption}`, `pdf` `{file, name}`,
`ticks` `{lines:[{id, text, done, at}]}`, `days` `{days:[{date, title, sub, icon}]}`,
`groups` `{groups:[{id, name, lines:[{id, text, done, at}]}]}` (lines merge like `ticks`; the newer row wins for names).
`at` is when a line was last ticked; a newer `at` wins, so set it to now to change a tick from the server.

Icons: bell, book-open, camera, check, feather, file-text, heart, image, layers, layout-grid, map-pin, mic,
notebook-pen, pen-tool, plane, plane-landing, plane-takeoff, printer, search, share-2, ship, tree-palm, tv.

Unknown kinds and block types are kept on the device and not shown.

## API
`POST /v1/register {token}` returns `{code, status}`. Everything else needs `Authorization: Bearer <token>`
from an approved device: `GET /v1/items?since=N`, `POST /v1/items {items}`, `GET|PUT /v1/files/<name>`.
New in 1.1 (also `watch` devices where noted):
- `GET /v1/find?type=watch|book&q=` (watch devices: `type=watch` only) returns `{"results":[{title,year,type,by,imdb,poster}]}`, at most 3, all strings, exact matches first. Movies and shows come from Cinemeta (TVmaze if fewer than 3), books from Open Library.
- `GET /v1/art?url=` (also watch) streams a JPEG, PNG, GIF or WebP from the poster hosts (metahub, TVmaze, Open Library covers and their archive.org redirects, Amazon). Max 2 MB.
- `POST /v1/refresh` body `{"id":"<parcel id>"}` or none for all. Checks a parcel at most once per 5 minutes. Returns `{"results":[{id,status}]}`. The hourly cron does the same for all parcels.

## Reminders, duties and parcels
These three kinds are stored in the generic `items` table. The body is JSON, and the Worker needs no change.

- `reminder`: title is the text. Body: `{"at": epoch ms, "zone", "repeat": null | {"every":"day|week|month|year","days":[1-7]}, "ring":"alert|ring", "wait":true, "snoozed": ms or 0, "done_at": ms or 0, "note"}`.
  One-off times are a fixed moment. Repeats follow the phone's local clock. Finishing a repeat moves `at` to the next one and keeps `"last_done"` (ms).
  `days` uses 1=Monday to 7=Sunday, and is used for weekly repeats.
- `duty`: written by the server only. Body: `{"start": ms, "end": ms, "type":"flight|standby|other"}`. It gives calendar dots, "After I land" and waiting.
- `parcel`: title is the item name. Body: `{"sub","carrier","number","url","stage":1-4,"status","eta":"YYYY-MM-DD","steps":[{"title","sub"}],"arrived":0 or ms,"updated":ms}`.
  `stage` is 1 shipped, 2 on its way, 3 out for delivery, 4 delivered. The screen matches `steps` by title (Shipped, On its way, Out for delivery, Delivered); any other, like Ordered, shows below as done.

### Parcel events
The Worker reads a parcel's `url` (only `www.bluedart.com` or `kn.shiprocket.co`) on each check and fills in:
`events` (`[{"at": ms or 0, "when": "31 Dec, 9:54 AM", "place", "text"}]`, newest first, IST), `stage` (never lowered),
`status` (newest scan), `eta` (`YYYY-MM-DD`, if the page gives one), `checked` (ms, set when the row is written), and
`trouble` (a short reason when the page can't be read or has no scans; removed on success).
The row is written only if something changed. `arrived` set (non-zero) stops the checks.
