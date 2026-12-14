# net

The outbound and wire layer for Clojure/Babashka programs: the HTTP and JSON
boundaries, SSE and JSON-RPC framing, and the OAuth/JWT auth primitives. It
sits on [host](https://github.com/kmetia/host) and below the MCP client, the
provider library and the kmet application.

## Namespaces

| Namespace | What it owns |
|---|---|
| `kmet.net.http` | the single HTTP entry point, direct and proxied |
| `kmet.net.json` | JSON parse and serialize through one boundary |
| `kmet.net.jsonrpc` | JSON-RPC request, response and framing |
| `kmet.net.jwt` | JWT claims, signing and verification |
| `kmet.net.oauth` | OAuth flows, PKCE and token refresh |
| `kmet.net.sse` | server-sent event framing and idle reads |

Every outbound HTTP request in a kmet-family project goes through
`kmet.net.http`; no other namespace may require an HTTP client or spawn
`curl`.

## Install

```clojure
{:deps {kmet/host {:git/url "https://github.com/kmetia/host.git"
                   :git/sha "<full-commit-sha>"}
        kmet/net {:git/url "https://github.com/kmetia/net.git"
                  :git/sha "<full-commit-sha>"}}}
```

The `:test` alias uses the sibling `../host` checkout.

## Tests

    bb test
    jolt test

The JVM suite uses `clojure -M:test`.

## ClojureNative JSON

Run the shared JSON contract with `jank --module-path src:test run test/native_json.jank`
(`bb test` also runs it). `kmet.net.json` preserves both arities of `parse-string`
and `generate-string`, including exact large integers, UTF-8/Unicode escapes,
keyword conversion, and the first-value parsing behavior of data.json.

The native codec limits nesting to 512 to bound stack use. It replaces lone
escaped UTF-16 surrogates with `?` because they cannot be represented in UTF-8.
Map iteration order and edge-case double spellings can differ between hosts;
serialized JSON should not be used as a canonical representation. The native
writer supports `:indent`, `:escape-unicode`, `:escape-slash`,
`:escape-js-separators`, `:key-fn` and `:value-fn`; JVM-specific hooks (such as
Java date formatters and custom writer implementations) do not carry over.

## ClojureNative HTTP (Linux)

Both transport settings use `curl` on `PATH` via `kmet.host.process`. The
transport handles only HTTP(S), verifies HTTPS certificates, and disables
`.curlrc`. `:proxy :env` uses curl's environment rules; `:none` disables the
proxy; an explicit map accepts `:url` and optional `:user`/`:pass`. Request
bodies are strings or JSON maps; `:as` supports `:string` and `:stream`.

Read a stream with `(http/read-chunk! (:body response))`. Chunks may split
UTF-8; assemble them before decoding. Read through EOF to detect transport
failures, and always call `(http/close! response)` in a `finally`. `close!`
and `abort!` are idempotent and reap the child even when the body is stalled.
Setting a request's cancel signal interrupts a pending header or body read.

The local HTTP/TLS fixture needs Python 3 and OpenSSL:

    jank --module-path src:test:../host/src run test/native_http.jank

## ClojureNative SSE

`kmet.net.sse/stream-loop` frames native HTTP chunks into lines and closes
its body on EOF, cancellation, timeouts, and errors. It handles CR, LF and
CRLF, even when split across chunks. Field parsing and multiline data
joining are shared with the JVM/Babashka backend. The Java reader helper
APIs remain JVM-only.

    jank --module-path src:test:../host/src run test/native_sse.jank

## License

Copyright © 2026 — present Marko Kocic <marko@euptera.com>

Licensed under the Eclipse Public License 2.0 ([EPL-2.0](LICENSE)).
