# Third-party web libraries

Unmodified upstream release files, committed so the app builds from a clean
checkout without network access. Update them with `scripts/fetch-vendor.sh`
(delete a file first to fetch it again).

| File | Package | Version | License | Source |
|---|---|---|---|---|
| marked.umd.js | marked | 18.1.2 | MIT | https://github.com/markedjs/marked |
| purify.min.js | dompurify | 3.4.17 | Apache-2.0 OR MPL-2.0 | https://github.com/cure53/DOMPurify |
| mermaid.min.js | mermaid | 10.9.1 | MIT | https://github.com/mermaid-js/mermaid |
| xterm/xterm.js, xterm/xterm.css | @xterm/xterm | 6.0.0 | MIT | https://github.com/xtermjs/xterm.js |
| xterm/addon-fit.js | @xterm/addon-fit | 0.11.0 | MIT | https://github.com/xtermjs/xterm.js |

Files are from `https://cdn.jsdelivr.net/npm/<package>@<version>/…`, the
packages' npm releases.
