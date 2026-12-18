# Notes server (Retrofit CRUD)

The **Analyst notes** screen stores notes on a small REST server running on your
computer, using [json-server](https://github.com/typicode/json-server). It gives
real Create / Read / Update / Delete endpoints backed by `db.json`.

## Run it

Requires Node.js. From the project root:

```
npx json-server@0.17.4 --watch notes-server/db.json --port 3000 --host 0.0.0.0
```

| Operation | HTTP | Retrofit (`NotesApi.kt`) |
|-----------|------|--------------------------|
| Read      | `GET /notes?packageName=...&_sort=updatedAt&_order=desc` | `@GET` + `@Query` |
| Create    | `POST /notes` | `@POST` + `@Body` |
| Replace   | `PUT /notes/{id}` | `@PUT` + `@Path` + `@Body` |
| Pin/unpin | `PATCH /notes/{id}` | `@PATCH` + `@Path` + `@Body` (only `pinned`, `updatedAt`) |
| Delete    | `DELETE /notes/{id}` | `@DELETE` returning `Response<Unit>` |

## Reaching it from the app

* **Emulator:** works as-is. The app uses `http://10.0.2.2:3000/`, which is the
  emulator's address for your computer's `localhost`.
* **Physical phone on the same Wi-Fi:** add your computer's LAN IP to
  `gradle.properties`, e.g. `notesBaseUrl=http://192.168.1.20:3000/`, and add the
  same IP as a `<domain>` in `app/src/main/res/xml/network_security_config.xml`
  (plain HTTP is only allowed for the hosts listed there).

If the server isn't running, the notes screen shows
"Can't reach the notes server … Is json-server running?" with a Retry button.
