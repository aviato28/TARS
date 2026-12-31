# Gargantua sync server

One Cloudflare Worker (`worker.js`), one D1 database (binding `DB`), one R2 bucket (binding `FILES`).
The app expects it at `https://gargantua.nbansal28.com`. Until it answers, the app works on its own.

## Deploy
1. Create a D1 database and run `schema.sql` on it.
2. Create an R2 bucket.
3. Upload `worker.js` as a module Worker with bindings `DB` and `FILES`.
4. Add the custom domain `gargantua.nbansal28.com`. No secrets or variables are needed.

## Approve a device
The app's Settings shows a six-letter pairing code once the server answers. Then:

    UPDATE devices SET status = 'approved' WHERE code = 'ABCDEF' AND status = 'waiting';

Set `status = 'revoked'` to cut a device off.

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

Block types: `heading` `{text}`, `text` `{text}`, `picture` `{file, caption}`, `pdf` `{file, name}`,
`ticks` `{lines:[{id, text, done, at}]}`, `days` `{days:[{date, title, sub, icon}]}`.
`at` is when a line was last ticked; a newer `at` wins, so set it to now to change a tick from the server.

Icons: bell, book-open, camera, check, feather, file-text, heart, image, layers, layout-grid, map-pin, mic,
notebook-pen, pen-tool, plane, plane-landing, plane-takeoff, printer, search, share-2, ship, tree-palm, tv.

Unknown kinds and block types are kept on the device and not shown.

## API
`POST /v1/register {token}` returns `{code, status}`. Everything else needs `Authorization: Bearer <token>`
from an approved device: `GET /v1/items?since=N`, `POST /v1/items {items}`, `GET|PUT /v1/files/<name>`.
