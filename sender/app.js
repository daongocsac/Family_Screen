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
    clearHistoryBtn: document.getElementById("clear-history-btn"),
    tvSessionCard: document.getElementById("tv-session-card"),
    statsLabel: document.getElementById("stats-label"),
    settingsBtn: document.getElementById("settings-btn"),
    settingsDialog: document.getElementById("settings-dialog"),
    settingsForm: document.getElementById("settings-form"),
    settingsCancelBtn: document.getElementById("settings-cancel-btn"),
    settingsError: document.getElementById("settings-error"),
    customRange: document.getElementById("custom-range"),
    rangeDate: document.getElementById("range-date"),
    rangeStart: document.getElementById("range-start"),
    rangeEnd: document.getElementById("range-end"),
    tvWatchedValue: document.getElementById("tv-watched-value"),
    tvSessionNote: document.getElementById("tv-session-note"),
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
  const STATS_FILTER_KEY = "family_screen_stats_filter_v1";
  let statsFilter = loadStatsFilter();
  let lastStats = null;
  let statsError = "";
  let statsRequestNo = 0;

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
      el.headerSubtitle.textContent = "";
      el.headerSubtitle.classList.add("hidden");
      el.tvSessionCard.classList.add("hidden");
      if (pollTimer) clearInterval(pollTimer);
      lastStats = null;
      if (el.settingsDialog.open) el.settingsDialog.close();
      return;
    }
    el.pairView.classList.add("hidden");
    el.mainView.classList.remove("hidden");
    el.tvStatusPill.classList.remove("hidden");
    el.headerSubtitle.textContent = `${session.device?.deviceName || "Tivi gia đình"} • ${session.senderName}`;
    el.headerSubtitle.classList.remove("hidden");
    fetchHistory();
    if (pollTimer) clearInterval(pollTimer);
    pollTimer = setInterval(fetchHistory, 8000);
  }

  function formatOpenedAtVi(ms) {
    const started = new Date(ms);
    const now = new Date();
    const hhmm = started.toLocaleTimeString("vi-VN", {
      hour: "2-digit",
      minute: "2-digit",
      hour12: false
    });
    const sameDay =
      started.getFullYear() === now.getFullYear() &&
      started.getMonth() === now.getMonth() &&
      started.getDate() === now.getDate();
    if (sameDay) return hhmm;
    const dayMonth = started.toLocaleDateString("vi-VN", {
      day: "2-digit",
      month: "2-digit"
    });
    return `${hhmm} (${dayMonth})`;
  }

  function formatWatchedDurationVi(durationMs) {
    const totalMinutes = Math.floor(Math.max(0, durationMs) / 60000);
    if (durationMs > 0 && totalMinutes < 1) return "Dưới 1 phút";
    if (totalMinutes < 60) return `${totalMinutes} phút`;
    const hours = Math.floor(totalMinutes / 60);
    return `${hours} giờ ${totalMinutes % 60} phút`;
  }

  // ---- Bộ lọc thống kê (tính theo giờ trên điện thoại) ----
  function toDateInput(d) {
    const p = (n) => String(n).padStart(2, "0");
    return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}`;
  }

  function loadStatsFilter() {
    const fallback = { type: "today", date: "", start: "08:00", end: "12:00" };
    try {
      return { ...fallback, ...JSON.parse(localStorage.getItem("family_screen_stats_filter_v1") || "{}") };
    } catch {
      return fallback;
    }
  }

  function rangeFor(filter) {
    const day = (offset) => {
      const d = new Date();
      d.setHours(0, 0, 0, 0);
      d.setDate(d.getDate() + offset);
      return d.getTime();
    };
    if (filter.type === "yesterday") return { from: day(-1), to: day(0), label: "Đã xem hôm qua" };
    if (filter.type === "7days") return { from: day(-6), to: day(1), label: "Đã xem 7 ngày gần nhất" };
    if (filter.type === "custom") {
      const at = (time) => new Date(`${filter.date}T${time}:00`);
      const from = at(filter.start);
      const to = at(filter.end);
      // Giờ kết thúc nhỏ hơn giờ bắt đầu: hiểu là sang ngày hôm sau
      if (to <= from) to.setDate(to.getDate() + 1);
      const [, m, d] = filter.date.split("-");
      return { from: from.getTime(), to: to.getTime(), label: `Đã xem ${d}/${m}, ${filter.start}–${filter.end}` };
    }
    return { from: day(0), to: day(1), label: "Đã xem hôm nay" };
  }

  async function fetchStats() {
    if (!session?.senderToken) return;
    const requestNo = ++statsRequestNo;
    const { from, to } = rangeFor(statsFilter);
    try {
      const data = await apiFetch(`/api/view-stats?from=${from}&to=${to}`);
      if (requestNo !== statsRequestNo) return;
      lastStats = data;
      statsError = "";
    } catch {
      if (requestNo !== statsRequestNo) return;
      statsError = "Chưa tải được thống kê.";
    }
    renderTvSessionBanner();
  }

  function renderTvSessionBanner() {
    if (!session?.senderToken) {
      el.tvSessionCard.classList.add("hidden");
      return;
    }
    el.tvSessionCard.classList.remove("hidden");
    const range = rangeFor(statsFilter);
    el.statsLabel.textContent = range.label;
    el.tvWatchedValue.textContent = lastStats ? formatWatchedDurationVi(lastStats.watchedMs) : "--";

    const notes = [];
    if (statsError) {
      notes.push(statsError);
    } else if (lastStats) {
      if (!lastStats.tvOnline) notes.push("TV đang tắt");
      else if (lastStats.screenOff) notes.push("TV đang nghỉ");
      else if (lastStats.onSinceMs) notes.push(`Đang mở từ ${formatOpenedAtVi(lastStats.onSinceMs)}`);
      if (!lastStats.trackingSinceMs) notes.push("Chưa có dữ liệu");
      else if (lastStats.trackingSinceMs > range.from) {
        notes.push(`Dữ liệu từ ${formatOpenedAtVi(lastStats.trackingSinceMs)}`);
      }
      if (lastStats.trackingSinceMs && !lastStats.screenAware) {
        notes.push("Cần cập nhật app TV để trừ lúc TV nghỉ");
      }
    }
    el.tvSessionNote.textContent = notes.join(" • ");
    el.tvSessionNote.classList.toggle("hidden", notes.length === 0);
  }

  function syncCustomRange() {
    const type = el.settingsForm.elements["stats-range"].value;
    el.customRange.classList.toggle("hidden", type !== "custom");
  }

  function openSettings() {
    el.settingsForm.elements["stats-range"].value = statsFilter.type;
    const today = new Date();
    const oldest = new Date();
    oldest.setDate(oldest.getDate() - 34);
    el.rangeDate.max = toDateInput(today);
    el.rangeDate.min = toDateInput(oldest);
    el.rangeDate.value = statsFilter.date || toDateInput(today);
    el.rangeStart.value = statsFilter.start;
    el.rangeEnd.value = statsFilter.end;
    showError(el.settingsError, "");
    syncCustomRange();
    el.settingsDialog.showModal();
  }

  function applySettings(event) {
    event.preventDefault();
    const type = el.settingsForm.elements["stats-range"].value;
    const next = { ...statsFilter, type };
    if (type === "custom") {
      next.date = el.rangeDate.value;
      next.start = el.rangeStart.value;
      next.end = el.rangeEnd.value;
      if (!next.date || !next.start || !next.end || next.start === next.end) {
        showError(el.settingsError, "Hãy chọn ngày, giờ bắt đầu và giờ kết thúc khác nhau.");
        return;
      }
    }
    statsFilter = next;
    localStorage.setItem(STATS_FILTER_KEY, JSON.stringify(next));
    lastStats = null;
    el.settingsDialog.close();
    renderTvSessionBanner();
    fetchStats();
  }

  function updateTvPill(online) {
    el.tvStatusPill.textContent = online ? "TV đang mở" : "TV chưa mở";
    el.tvStatusPill.className = online ? "pill pill-ok" : "pill pill-warn";
    renderTvSessionBanner();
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

  async function deleteMessage(messageId) {
    if (!confirm("Xóa tin nhắn này khỏi danh sách đã gửi?")) return;
    try {
      await apiFetch(`/api/messages/${messageId}`, { method: "DELETE" });
      setStatus("Đã xóa tin nhắn.");
      fetchHistory();
    } catch (err) {
      setStatus(err.message, true);
    }
  }

  async function clearAllMessages() {
    if (!confirm("Xóa toàn bộ tin nhắn đã gửi? (Không thể hoàn tác)")) return;
    el.clearHistoryBtn.disabled = true;
    try {
      await apiFetch("/api/messages", { method: "DELETE" });
      setStatus("Đã xóa toàn bộ tin nhắn đã gửi.");
      fetchHistory();
    } catch (err) {
      setStatus(err.message, true);
    } finally {
      el.clearHistoryBtn.disabled = false;
    }
  }

  async function fetchHistory() {
    if (!session?.senderToken) return;
    fetchStats();
    try {
      const data = await apiFetch("/api/messages?sinceSeq=0");
      updateTvPill(Boolean(data.tvOnline));
      const items = data.messages || [];
      el.clearHistoryBtn.classList.toggle("hidden", items.length === 0);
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

        const actions = document.createElement("div");
        actions.className = "history-actions";

        const dismissBtn = document.createElement("button");
        dismissBtn.type = "button";
        dismissBtn.className = "btn-link";
        dismissBtn.textContent = "Đóng trên TV";
        dismissBtn.onclick = () => dismissOnTv(msg.id);

        const deleteBtn = document.createElement("button");
        deleteBtn.type = "button";
        deleteBtn.className = "btn-link danger";
        deleteBtn.textContent = "Xóa";
        deleteBtn.onclick = () => deleteMessage(msg.id);

        actions.append(dismissBtn, deleteBtn);
        card.appendChild(actions);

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
  el.settingsBtn.addEventListener("click", openSettings);
  el.settingsCancelBtn.addEventListener("click", () => el.settingsDialog.close());
  el.settingsForm.addEventListener("submit", applySettings);
  el.settingsForm.addEventListener("change", syncCustomRange);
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
  el.clearHistoryBtn.addEventListener("click", clearAllMessages);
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

  document.addEventListener("visibilitychange", () => {
    if (!document.hidden && session?.senderToken) {
      fetchHistory();
    }
  });

  renderView();
})();
