(() => {
  const STORAGE_KEY = "family_screen_sender_session_v1";

  const el = {
    headerSubtitle: document.getElementById("header-subtitle"),
    tvStatusPill: document.getElementById("tv-status-pill"),
    pairView: document.getElementById("pair-view"),
    mainView: document.getElementById("main-view"),
    senderNameInput: document.getElementById("sender-name-input"),
    pairCodeInput: document.getElementById("pair-code-input"),
    pairSubmitBtn: document.getElementById("pair-submit-btn"),
    pairError: document.getElementById("pair-error"),
    unpairBtn: document.getElementById("unpair-btn"),
    messageInput: document.getElementById("message-input"),
    cameraInput: document.getElementById("camera-input"),
    galleryInput: document.getElementById("gallery-input"),
    photoPreviewWrap: document.getElementById("photo-preview-wrap"),
    photoPreview: document.getElementById("photo-preview"),
    photoSizeLabel: document.getElementById("photo-size-label"),
    removePhotoBtn: document.getElementById("remove-photo-btn"),
    importantCheckbox: document.getElementById("important-checkbox"),
    turnOffCheckbox: document.getElementById("turn-off-checkbox"),
    customSenderInput: document.getElementById("custom-sender-input"),
    sendBtn: document.getElementById("send-btn"),
    composeStatus: document.getElementById("compose-status"),
    refreshHistoryBtn: document.getElementById("refresh-history-btn"),
    historyList: document.getElementById("history-list")
  };

  const DURATION_KEY = "family_screen_duration_v1";
  const SENDER_CHOICE_KEY = "family_screen_sender_choice_v1";
  const SENDER_CUSTOM_KEY = "family_screen_sender_custom_v1";
  let session = loadSession();
  let selectedDuration = loadDuration();
  let selectedSenderChoice = localStorage.getItem(SENDER_CHOICE_KEY) || "Bố mẹ";
  let compressedBlob = null;
  let previewObjectUrl = null;
  let pollTimer = null;

  function applySenderChoice(choice) {
    selectedSenderChoice = choice;
    localStorage.setItem(SENDER_CHOICE_KEY, choice);
    document.querySelectorAll("[data-sender]").forEach((btn) => {
      btn.classList.toggle("active", btn.getAttribute("data-sender") === choice);
    });
    const isCustom = choice === "__custom__";
    el.customSenderInput.classList.toggle("hidden", !isCustom);
    if (isCustom && !el.customSenderInput.value) {
      el.customSenderInput.value = localStorage.getItem(SENDER_CUSTOM_KEY) || "";
    }
  }

  function resolveSenderName() {
    if (selectedSenderChoice === "__custom__") {
      const custom = el.customSenderInput.value.trim();
      localStorage.setItem(SENDER_CUSTOM_KEY, custom);
      return custom || session?.senderName || "Bố mẹ";
    }
    return selectedSenderChoice || session?.senderName || "Bố mẹ";
  }

  function loadDuration() {
    const saved = Number(localStorage.getItem(DURATION_KEY) || 30);
    return [15, 30, 60, 180, 300].includes(saved) ? saved : 30;
  }

  function setDuration(seconds) {
    selectedDuration = seconds;
    localStorage.setItem(DURATION_KEY, String(seconds));
    document.querySelectorAll("[data-duration]").forEach((btn) => {
      const val = Number(btn.getAttribute("data-duration"));
      btn.classList.toggle("active", val === selectedDuration);
    });
  }

  function formatDurationLabel(seconds) {
    const s = Number(seconds || 30);
    if (s >= 60 && s % 60 === 0) return `${s / 60} phút`;
    if (s >= 60) return `${Math.floor(s / 60)}p${s % 60}s`;
    return `${s}s`;
  }

  function loadSession() {
    try {
      return JSON.parse(localStorage.getItem(STORAGE_KEY) || "null");
    } catch {
      return null;
    }
  }

  function saveSession(next) {
    session = next;
    if (next) {
      localStorage.setItem(STORAGE_KEY, JSON.stringify(next));
    } else {
      localStorage.removeItem(STORAGE_KEY);
    }
  }

  function showError(node, text) {
    if (!text) {
      node.classList.add("hidden");
      node.textContent = "";
      return;
    }
    node.textContent = text;
    node.classList.remove("hidden");
  }

  function setStatus(text, isError = false) {
    el.composeStatus.textContent = text;
    el.composeStatus.classList.remove("hidden");
    el.composeStatus.className = isError ? "error-text" : "status-text";
  }

  function renderView() {
    if (!session?.senderToken) {
      el.pairView.classList.remove("hidden");
      el.mainView.classList.add("hidden");
      el.tvStatusPill.classList.add("hidden");
      el.headerSubtitle.textContent = "Ghép nối với tivi nhà bạn";
      if (pollTimer) clearInterval(pollTimer);
      return;
    }
    el.pairView.classList.add("hidden");
    el.mainView.classList.remove("hidden");
    el.tvStatusPill.classList.remove("hidden");
    el.headerSubtitle.textContent = `${session.device?.deviceName || "Tivi gia đình"} • ${session.senderName}`;
    fetchHistory();
    if (pollTimer) clearInterval(pollTimer);
    pollTimer = setInterval(fetchHistory, 8000);
  }

  function updateTvPill(online) {
    el.tvStatusPill.textContent = online ? "TV đang mở" : "TV chưa mở";
    el.tvStatusPill.className = online ? "pill pill-ok" : "pill pill-warn";
  }

  async function apiFetch(path, options = {}) {
    const headers = new Headers(options.headers || {});
    if (session?.senderToken) {
      headers.set("Authorization", `Bearer ${session.senderToken}`);
    }
    const res = await fetch(path, { ...options, headers });
    const data = await res.json().catch(() => ({}));
    if (!res.ok) {
      throw new Error(data.error || "Có lỗi xảy ra, bạn thử lại nhé.");
    }
    return data;
  }

  // Client-side image compression using Canvas (keeps upload fast & TV RAM safe)
  async function compressImage(file) {
    const bitmap = await createImageBitmap(file);
    const maxDim = 1600;
    const scale = Math.min(1, maxDim / Math.max(bitmap.width, bitmap.height));
    const width = Math.max(1, Math.round(bitmap.width * scale));
    const height = Math.max(1, Math.round(bitmap.height * scale));
    const canvas = document.createElement("canvas");
    canvas.width = width;
    canvas.height = height;
    const ctx = canvas.getContext("2d");
    ctx.drawImage(bitmap, 0, 0, width, height);
    bitmap.close();
    return new Promise((resolve, reject) => {
      canvas.toBlob(
        (blob) => (blob ? resolve(blob) : reject(new Error("Không nén được ảnh."))),
        "image/jpeg",
        0.82
      );
    });
  }

  async function handlePickedFile(file) {
    if (!file) return;
    try {
      setStatus("Đang chuẩn bị ảnh...");
      const blob = await compressImage(file);
      compressedBlob = blob;
      if (previewObjectUrl) URL.revokeObjectURL(previewObjectUrl);
      previewObjectUrl = URL.createObjectURL(blob);
      el.photoPreview.src = previewObjectUrl;
      el.photoSizeLabel.textContent = `Ảnh đã nén gọn (${Math.round(blob.size / 1024)} KB)`;
      el.photoPreviewWrap.classList.remove("hidden");
      el.composeStatus.classList.add("hidden");
    } catch (err) {
      setStatus(err.message, true);
    }
  }

  function clearSelectedPhoto() {
    compressedBlob = null;
    if (previewObjectUrl) URL.revokeObjectURL(previewObjectUrl);
    previewObjectUrl = null;
    el.photoPreview.src = "";
    el.photoPreviewWrap.classList.add("hidden");
    el.cameraInput.value = "";
    el.galleryInput.value = "";
  }

  async function handlePair() {
    showError(el.pairError, "");
    const pairCode = el.pairCodeInput.value.replace(/\D/g, "").trim();
    const senderName = el.senderNameInput.value.trim() || "Bố mẹ";
    if (pairCode.length !== 6) {
      showError(el.pairError, "Vui lòng nhập đủ 6 chữ số hiện trên màn hình tivi.");
      return;
    }
    el.pairSubmitBtn.disabled = true;
    try {
      const data = await apiFetch("/api/pair/claim", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ pairCode, senderName })
      });
      saveSession(data);
      renderView();
    } catch (err) {
      showError(el.pairError, err.message);
    } finally {
      el.pairSubmitBtn.disabled = false;
    }
  }

  function makeClientMsgId() {
    if (crypto.randomUUID) return crypto.randomUUID();
    return `c-${Date.now()}-${Math.random().toString(16).slice(2)}`;
  }

  async function handleSend() {
    const text = el.messageInput.value.trim();
    if (!text && !compressedBlob) {
      setStatus("Bạn hãy gõ tin nhắn hoặc chọn một ảnh trước nhé.", true);
      return;
    }
    el.sendBtn.disabled = true;
    setStatus("Đang gửi lên tivi...");
    try {
      let mediaId = null;
      if (compressedBlob) {
        const form = new FormData();
        form.append("image", compressedBlob, "photo.jpg");
        const uploaded = await apiFetch("/api/media", { method: "POST", body: form });
        mediaId = uploaded.mediaId;
      }
      const chosenSenderName = resolveSenderName();
      const willTurnOff = Boolean(el.turnOffCheckbox.checked);
      const res = await apiFetch("/api/messages", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({
          clientMsgId: makeClientMsgId(),
          senderName: chosenSenderName,
          text,
          mediaId,
          priority: el.importantCheckbox.checked ? "IMPORTANT" : "NORMAL",
          durationSeconds: selectedDuration,
          turnOffTvAfter: willTurnOff
        })
      });
      el.messageInput.value = "";
      el.importantCheckbox.checked = false;
      el.turnOffCheckbox.checked = false;
      clearSelectedPhoto();
      updateTvPill(Boolean(res.tvOnline));
      setStatus(
        res.tvOnline
          ? (willTurnOff
              ? "Đã gửi! Hết giờ thông báo TV sẽ tự dừng & tắt."
              : "Đã gửi! Tin nhắn đang hiện trên tivi.")
          : "Đã lưu! Tin sẽ tự hiện ngay khi tivi bật lại."
      );
      fetchHistory();
    } catch (err) {
      setStatus(err.message, true);
    } finally {
      el.sendBtn.disabled = false;
    }
  }

  function formatStatusLabel(status) {
    if (status === "DISPLAYED") return { label: "Tivi đã hiện", cls: "pill-ok" };
    if (status === "SENT") return { label: "Đã chuyển tới TV", cls: "pill-ok" };
    return { label: "Đang chờ TV", cls: "pill-warn" };
  }

  function formatTime(ms) {
    return new Date(ms).toLocaleString("vi-VN", {
      hour: "2-digit",
      minute: "2-digit",
      day: "2-digit",
      month: "2-digit"
    });
  }

  async function dismissOnTv(messageId) {
    try {
      await apiFetch(`/api/messages/${messageId}/dismiss`, { method: "POST" });
      setStatus("Đã gửi lệnh đóng thông báo trên tivi.");
    } catch (err) {
      setStatus(err.message, true);
    }
  }

  async function fetchHistory() {
    if (!session?.senderToken) return;
    try {
      const data = await apiFetch("/api/messages?sinceSeq=0");
      updateTvPill(Boolean(data.tvOnline));
      const items = data.messages || [];
      if (items.length === 0) {
        el.historyList.innerHTML = `<p class="helper">Chưa có tin nhắn nào.</p>`;
        return;
      }
      el.historyList.innerHTML = "";
      items.slice(0, 20).forEach((msg) => {
        const st = formatStatusLabel(msg.status);
        const card = document.createElement("div");
        card.className = "history-item";

        const meta = document.createElement("div");
        meta.className = "history-meta";
        const time = document.createElement("span");
        const offNote = msg.turnOffTvAfter ? " • Tắt TV" : "";
        time.textContent = `${msg.senderName} • ${formatTime(msg.createdAtMs)} • ${formatDurationLabel(msg.durationSeconds)}${offNote}`;
        const badge = document.createElement("span");
        badge.className = `pill ${st.cls}`;
        badge.textContent = st.label;
        meta.append(time, badge);
        card.appendChild(meta);

        const body = document.createElement("p");
        body.textContent = msg.text;
        card.appendChild(body);

        if (msg.imageUrl) {
          const img = document.createElement("img");
          img.src = msg.imageUrl;
          img.alt = "Ảnh đã gửi";
          img.loading = "lazy";
          card.appendChild(img);
        }

        const dismissBtn = document.createElement("button");
        dismissBtn.type = "button";
        dismissBtn.className = "btn-link";
        dismissBtn.textContent = "Đóng trên TV";
        dismissBtn.onclick = () => dismissOnTv(msg.id);
        card.appendChild(dismissBtn);

        el.historyList.appendChild(card);
      });
    } catch (err) {
      if (err.message.includes("Chưa xác thực")) {
        saveSession(null);
        renderView();
      }
    }
  }

  // Event listeners
  el.pairSubmitBtn.addEventListener("click", handlePair);
  el.unpairBtn.addEventListener("click", () => {
    if (confirm("Ngắt kết nối điện thoại khỏi tivi này?")) {
      saveSession(null);
      renderView();
    }
  });
  el.cameraInput.addEventListener("change", (e) => handlePickedFile(e.target.files?.[0]));
  el.galleryInput.addEventListener("change", (e) => handlePickedFile(e.target.files?.[0]));
  el.removePhotoBtn.addEventListener("click", clearSelectedPhoto);
  el.sendBtn.addEventListener("click", handleSend);
  el.refreshHistoryBtn.addEventListener("click", fetchHistory);
  document.querySelectorAll("[data-quick]").forEach((btn) => {
    btn.addEventListener("click", () => {
      el.messageInput.value = btn.getAttribute("data-quick") || "";
      el.messageInput.focus();
    });
  });
  document.querySelectorAll("[data-duration]").forEach((btn) => {
    btn.addEventListener("click", () => {
      setDuration(Number(btn.getAttribute("data-duration") || 30));
    });
  });
  document.querySelectorAll("[data-sender]").forEach((btn) => {
    btn.addEventListener("click", () => {
      const choice = btn.getAttribute("data-sender") || "Bố mẹ";
      applySenderChoice(choice);
      if (choice === "__custom__") el.customSenderInput.focus();
    });
  });
  el.customSenderInput.addEventListener("input", () => {
    localStorage.setItem(SENDER_CUSTOM_KEY, el.customSenderInput.value.trim());
  });
  setDuration(selectedDuration);
  applySenderChoice(selectedSenderChoice);

  // Pre-fill 6-digit PIN if opened from QR link (?code=123456)
  const params = new URLSearchParams(window.location.search);
  const codeFromQr = params.get("code");
  if (codeFromQr && /^\d{6}$/.test(codeFromQr)) {
    el.pairCodeInput.value = codeFromQr;
  }

  if ("serviceWorker" in navigator) {
    navigator.serviceWorker.register("./sw.js").catch(() => {});
  }

  renderView();
})();
