(() => {
    "use strict";

    const chat = document.getElementById("chat");
    const emptyState = document.getElementById("emptyState");
    const form = document.getElementById("chatForm");
    const input = document.getElementById("message");
    const sendBtn = document.getElementById("send");
    const reindexBtn = document.getElementById("reindex");
    const statusEl = document.getElementById("status");
    const indexInfo = document.getElementById("indexInfo");
    const userTemplate = document.getElementById("userTemplate");
    const assistantTemplate = document.getElementById("assistantTemplate");

    let sending = false;

    // ---------- tiny markdown renderer ----------
    function escapeHtml(s) {
        return s.replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;");
    }

    function renderInline(s) {
        return s
            .replace(/`([^`]+)`/g, (_, c) => `<code>${c}</code>`)
            .replace(/\*\*([^*]+)\*\*/g, "<strong>$1</strong>")
            .replace(/(^|[^*])\*([^*]+)\*/g, "$1<em>$2</em>")
            .replace(/\[([^\]]+)\]\((https?:\/\/[^\s)]+)\)/g, '<a href="$2" target="_blank" rel="noopener">$1</a>');
    }

    function renderMarkdown(md) {
        const blocks = [];
        // pull out fenced code blocks first (on raw text), escape their content
        const stripped = md.replace(/```(\w+)?\n([\s\S]*?)```/g, (_, lang, code) => {
            blocks.push(`<pre><code>${escapeHtml(code.replace(/\n$/, ""))}</code></pre>`);
            return `\n@@CODE_${blocks.length - 1}@@\n`;
        });

        const lines = stripped.split("\n");
        let html = "";
        let list = null;      // 'ul' | 'ol' | null
        let para = [];

        const flushPara = () => {
            if (para.length) { html += `<p>${para.map((l) => renderInline(escapeHtml(l))).join("<br>")}</p>`; para = []; }
        };
        const closeList = () => { if (list) { html += `</${list}>`; list = null; } };

        for (const raw of lines) {
            const line = raw.trimEnd();
            const placeholder = line.trim().match(/^@@CODE_(\d+)@@$/);
            if (placeholder) { flushPara(); closeList(); html += blocks[+placeholder[1]]; continue; }

            if (line.trim() === "") { flushPara(); closeList(); continue; }

            let m;
            if ((m = line.match(/^(#{1,3})\s+(.*)$/))) {
                flushPara(); closeList();
                const level = m[1].length;
                html += `<h${level}>${renderInline(escapeHtml(m[2].trim()))}</h${level}>`;
            } else if ((m = line.match(/^\s*[-*]\s+(.*)$/))) {
                flushPara();
                if (list !== "ul") { closeList(); html += "<ul>"; list = "ul"; }
                html += `<li>${renderInline(escapeHtml(m[1]))}</li>`;
            } else if ((m = line.match(/^\s*\d+\.\s+(.*)$/))) {
                flushPara();
                if (list !== "ol") { closeList(); html += "<ol>"; list = "ol"; }
                html += `<li>${renderInline(escapeHtml(m[1]))}</li>`;
            } else if ((m = line.match(/^\s*>\s?(.*)$/))) {
                flushPara(); closeList();
                html += `<blockquote>${renderInline(escapeHtml(m[1]))}</blockquote>`;
            } else {
                closeList();
                para.push(line);
            }
        }
        flushPara(); closeList();
        return html;
    }

    function renderAssistant(text) { return renderMarkdown(text); }

    // ---------- chat ----------
    function addUserMessage(text) {
        hideEmpty();
        const node = userTemplate.content.cloneNode(true);
        node.querySelector(".bubble").textContent = text;
        chat.appendChild(node);
        scrollDown();
    }

    function addTyping() {
        const node = assistantTemplate.content.cloneNode(true);
        const el = node.querySelector(".message");
        el.classList.add("typing");
        el.querySelector(".bubble").innerHTML = `<span class="dots"><span></span><span></span><span></span></span>`;
        const sourcesEl = el.querySelector(".sources");
        if (sourcesEl) { sourcesEl.hidden = true; }   // keep node; we reveal it after answer
        chat.appendChild(node);
        scrollDown();
        return chat.lastElementChild;
    }

    function fillAssistant(el, answer, sources) {
        el.classList.remove("typing");
        const bubble = el.querySelector(".bubble");
        if (bubble) { bubble.innerHTML = renderAssistant(answer || ""); }

        const sourcesEl = el.querySelector(".sources");
        const list = el.querySelector(".source-list");
        if (sourcesEl && list) {
            list.innerHTML = "";
            if (sources && sources.length) {
                for (const s of sources) {
                    const li = document.createElement("li");
                    const score = typeof s.score === "number" ? `<span class="src-score">${(s.score * 100).toFixed(0)}%</span>` : "";
                    li.innerHTML =
                        `<div class="src-title">${escapeHtml(s.title || "untitled")} ${score}</div>` +
                        `<div class="src-path">${escapeHtml(s.path || "")}</div>` +
                        (s.snippet ? `<div class="src-snippet">${escapeHtml(s.snippet)}</div>` : "");
                    list.appendChild(li);
                }
                sourcesEl.hidden = false;
            } else {
                sourcesEl.hidden = true;
            }
        }
        scrollDown();
    }

    function addAssistantError(el, message) {
        el.classList.remove("typing");
        el.querySelector(".bubble").innerHTML = `<span class="error">${escapeHtml(message)}</span>`;
        scrollDown();
    }

    async function sendMessage(text) {
        if (sending || !text.trim()) return;
        sending = true;
        sendBtn.disabled = true;
        addUserMessage(text);
        input.value = "";
        autosize();
        const typing = addTyping();

        // 1) talk to the backend — failures here are request/server/Ollama issues
        let data;
        try {
            const res = await fetch("/api/chat", {
                method: "POST",
                headers: { "Content-Type": "application/json" },
                body: JSON.stringify({ message: text })
            });
            if (!res.ok) {
                const detail = await res.text().catch(() => "");
                throw new Error(`server returned ${res.status}${detail ? " — " + detail.slice(0, 300) : ""}`);
            }
            data = await res.json();
        } catch (err) {
            console.error("chat request failed", err);
            addAssistantError(typing, "Request failed: " + err.message +
                " — check that the app and Ollama are running, a model is pulled, and the vault is indexed (GET /api/status).");
            sending = false; sendBtn.disabled = false; input.focus();
            return;
        }

        // 2) render — failures here are UI bugs, not Ollama
        try {
            fillAssistant(typing, data.answer, data.sources);
        } catch (err) {
            console.error("render failed", err);
            addAssistantError(typing, data.answer || "Received an answer but couldn't render it.");
        } finally {
            sending = false;
            sendBtn.disabled = false;
            input.focus();
        }
    }

    function hideEmpty() { if (emptyState) emptyState.remove(); }
    function scrollDown() { chat.scrollTop = chat.scrollHeight; }
    function autosize() { input.style.height = "auto"; input.style.height = Math.min(input.scrollHeight, 160) + "px"; }

    // ---------- events ----------
    form.addEventListener("submit", (e) => { e.preventDefault(); sendMessage(input.value); });
    input.addEventListener("input", autosize);
    input.addEventListener("keydown", (e) => {
        if (e.key === "Enter" && !e.shiftKey) { e.preventDefault(); sendMessage(input.value); }
    });
    document.querySelectorAll(".suggestion").forEach((btn) => btn.addEventListener("click", () => {
        input.value = btn.textContent.replace(/…$/, "").trim();
        input.focus(); autosize();
    }));

    reindexBtn.addEventListener("click", async () => {
        reindexBtn.disabled = true;
        setStatus("indexing", "indexing");
        try {
            await fetch("/api/ingest", { method: "POST" });
            await refreshStatus();
        } catch { setStatus("error", "error"); }
        finally { reindexBtn.disabled = false; }
    });

    // ---------- status ----------
    function setStatus(cls, label) {
        statusEl.className = "status status--" + cls;
        statusEl.textContent = label;
    }

    async function refreshStatus() {
        try {
            const res = await fetch("/api/status");
            if (!res.ok) return;
            const s = await res.json();
            const state = (s.state || "idle").toLowerCase();
            setStatus(state, state);
            if (s.chunksIndexed != null && s.notesIndexed != null && s.state === "READY") {
                indexInfo.textContent = `${s.notesIndexed} notes · ${s.chunksIndexed} chunks indexed`;
            } else if (s.state === "ERROR" && s.lastError) {
                indexInfo.textContent = "indexing error: " + s.lastError;
            }
            if (s.state === "INDEXING") { setTimeout(refreshStatus, 1500); }
        } catch { /* ignore */ }
    }

    refreshStatus();
    setInterval(refreshStatus, 8000);
})();
