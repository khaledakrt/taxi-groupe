const STORAGE_KEY = "taxi_groupe_admin_catalog_v3";
const API_BASE = location.port === "5500" ? "http://127.0.0.1:8090/api" : "/api";
function adminKey() {
  return (window.TaxiAuth && TaxiAuth.getAdminKey()) ||
    localStorage.getItem("taxi_admin_api_key") ||
    "";
}

let catalog = { cities: [], regions: [], routes: [] };
let drawing = false;
let draftPath = [];
let draftLine = null;
let draftMarkers = [];
let routeLayers = [];
let labelLayers = [];
/** null | 'start' | 'end' — clic début/fin de rue */
let streetPickMode = null;
let streetStart = null; // { lat, lng, name }
let streetEnd = null;
let streetStartMarker = null;
let streetEndMarker = null;
let placeMarker = null; // marqueur centre ville / zone
/** 'street' | 'highway' */
let routeKind = "street";
let routeSaving = false;

if (typeof L === "undefined") {
  document.body.insertAdjacentHTML(
    "afterbegin",
    `<div style="padding:16px;background:#fdecea;color:#a61b12;font-weight:700">Erreur: Leaflet non chargé. Recharge la page.</div>`
  );
  throw new Error("Leaflet missing");
}

const map = L.map("map", {
  doubleClickZoom: false
}).setView([36.8065, 10.1815], 12);
L.tileLayer("https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png", {
  maxZoom: 19,
  attribution: "&copy; OpenStreetMap"
}).addTo(map);

let drawArmed = false; // bouton « Activer le tracé »
let pointerDownAt = null;

function activeMapView() {
  return document.querySelector(".view-panel.active")?.dataset?.view || "";
}

function refreshMapSize() {
  map.invalidateSize(true);
  setTimeout(() => map.invalidateSize(true), 50);
  setTimeout(() => map.invalidateSize(true), 250);
}

function setDrawArmed(on) {
  drawArmed = !!on;
  drawing = drawArmed;
  const btn = document.getElementById("btnToggleDraw");
  const shield = document.getElementById("mapDrawShield");
  const title = document.getElementById("drawCoachTitle");
  if (btn) {
    btn.textContent = drawArmed ? "Tracé actif — recliquer pour pause" : "1 · Activer le tracé";
    btn.classList.toggle("is-draw-on", drawArmed);
  }
  if (shield) shield.hidden = !drawArmed;
  if (title) {
    title.textContent = drawArmed
      ? "Clique la carte pour poser des points"
      : "Appuie sur « Tracer » puis clique la carte";
  }
  const container = map.getContainer();
  container.style.cursor = drawArmed ? "crosshair" : "";
}

function latLngFromPointerEvent(e) {
  const container = map.getContainer();
  const rect = container.getBoundingClientRect();
  const x = e.clientX - rect.left;
  const y = e.clientY - rect.top;
  return map.containerPointToLatLng(L.point(x, y));
}

let lastPickAt = 0;
function handleMapPick(latlng) {
  const now = Date.now();
  if (now - lastPickAt < 350) return; // évite double clic native+Leaflet
  lastPickAt = now;
  const activeView = activeMapView();
  try {
    if (activeView === "cities") {
      setCityCenter(latlng.lat, latlng.lng, "Centre de ville choisi");
      showRouteToast("Centre de ville placé");
      return;
    }
    if (activeView === "regions") {
      setRegionCenter(latlng.lat, latlng.lng, "Centre de zone choisi");
      showRouteToast("Centre de zone placé");
      return;
    }
    if (activeView === "routes") {
      if (!drawArmed) setDrawArmed(true);
      addRoutePoint(latlng);
      return;
    }
    showRouteToast("Ouvre « Lignes » puis Active le tracé");
  } catch (err) {
    console.error(err);
    alert("Erreur tracé: " + (err.message || err));
  }
}

// Capture native (contourne les bugs Leaflet / calques)
(function bindNativeMapPick() {
  const container = map.getContainer();
  container.addEventListener(
    "pointerdown",
    (e) => {
      if (e.button != null && e.button !== 0) return;
      pointerDownAt = { x: e.clientX, y: e.clientY, t: Date.now() };
    },
    { passive: true }
  );
  container.addEventListener(
    "pointerup",
    (e) => {
      if (!pointerDownAt) return;
      const dx = e.clientX - pointerDownAt.x;
      const dy = e.clientY - pointerDownAt.y;
      const moved = Math.hypot(dx, dy);
      pointerDownAt = null;
      if (moved > 12) return; // c’était un drag (pan)
      const view = activeMapView();
      if (view === "routes" && !drawArmed) {
        // force l’utilisateur à activer, sauf s’il clique après activation
        showRouteToast("Clique d’abord « Activer le tracé »");
        const btn = document.getElementById("btnToggleDraw");
        btn?.classList.add("pulse-attention");
        setTimeout(() => btn?.classList.remove("pulse-attention"), 1200);
        return;
      }
      if (view === "cities" || view === "regions" || (view === "routes" && drawArmed)) {
        handleMapPick(latLngFromPointerEvent(e));
      }
    },
    { passive: true }
  );
})();

// Fallback Leaflet
map.on("click", (e) => {
  const view = activeMapView();
  if (view === "cities" || view === "regions") handleMapPick(e.latlng);
  else if (view === "routes" && drawArmed) handleMapPick(e.latlng);
});

const citiesList = document.getElementById("citiesList");
const regionsList = document.getElementById("regionsList");
const routesList = document.getElementById("routesList");
const routeCity = document.getElementById("routeCity");
const routeRegion = document.getElementById("routeRegion");
const regionCity = document.getElementById("regionCity");
const routePath = document.getElementById("routePath");

function loadCatalogFromStorage() {
  try {
    const raw = localStorage.getItem(STORAGE_KEY);
    if (!raw) return null;
    return JSON.parse(raw);
  } catch {
    return null;
  }
}

function normalizeCatalog(data) {
  return {
    cities: Array.isArray(data?.cities) ? data.cities : [],
    regions: Array.isArray(data?.regions) ? data.regions : [],
    routes: Array.isArray(data?.routes) ? data.routes : []
  };
}

async function initCatalog() {
  // 1) catalogue serveur (source de vérité)
  try {
    const res = await fetch(`${API_BASE}/catalog`);
    if (res.ok) {
      const remote = normalizeCatalog(await res.json());
      if (remote.cities.length || remote.routes.length) {
        catalog = remote;
        localStorage.setItem(STORAGE_KEY, JSON.stringify(catalog));
        render();
        return;
      }
    }
  } catch {
    /* fallback local */
  }
  const stored = loadCatalogFromStorage();
  if (stored?.cities?.length || stored?.routes?.length) {
    catalog = normalizeCatalog(stored);
  } else {
    const res = await fetch("default_catalog.json");
    catalog = normalizeCatalog(await res.json());
    localStorage.setItem(STORAGE_KEY, JSON.stringify(catalog));
  }
  render();
}

function saveCatalog() {
  localStorage.setItem(STORAGE_KEY, JSON.stringify(catalog));
  render();
  fetch(`${API_BASE}/catalog`, {
    method: "PUT",
    headers: {
      "Content-Type": "application/json",
      "X-Admin-Key": adminKey()
    },
    body: JSON.stringify(catalog)
  })
    .then(async (res) => {
      if (!res.ok) {
        const data = await res.json().catch(() => ({}));
        console.warn("Catalog sync failed", data);
        showRouteToast("⚠ Ligne locale OK — sync serveur échouée (reconnecte-toi admin)");
      }
    })
    .catch(() => {
      showRouteToast("⚠ Ligne locale OK — serveur injoignable");
    });
}

function slugify(text) {
  return String(text || "")
    .normalize("NFD")
    .replace(/[\u0300-\u036f]/g, "")
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, "_")
    .replace(/^_|_$/g, "")
    .slice(0, 40);
}

function uniqueId(base, existingIds) {
  let id = base || `item_${Date.now() % 100000}`;
  if (!existingIds.includes(id)) return id;
  let i = 2;
  while (existingIds.includes(`${id}_${i}`)) i += 1;
  return `${id}_${i}`;
}

function setWizardStep(listId, step) {
  const list = document.getElementById(listId);
  if (!list) return;
  list.querySelectorAll("li").forEach((li) => {
    const n = Number(li.dataset.step);
    li.classList.toggle("is-active", n === step);
    li.classList.toggle("is-done", n < step);
  });
}

function updateCityStatus() {
  const center = document.getElementById("cityCenter")?.value?.trim();
  const text = document.getElementById("cityStatusText");
  const name = document.getElementById("cityName")?.value?.trim();
  if (text) {
    text.textContent = center
      ? `Centre choisi · ${center}`
      : "Pas encore choisi — clique sur la carte";
  }
  if (name && center) setWizardStep("citySteps", 3);
  else if (name) setWizardStep("citySteps", 2);
  else setWizardStep("citySteps", 1);
}

function updateRegionStatus() {
  const center = document.getElementById("regionCenter")?.value?.trim();
  const text = document.getElementById("regionStatusText");
  const name = document.getElementById("regionName")?.value?.trim();
  const size = document.getElementById("regionSize");
  const delta = document.getElementById("regionDelta");
  if (size && delta) delta.value = size.value;
  if (text) {
    text.textContent = center
      ? `Centre choisi · ${center}`
      : "Pas encore choisi — clique sur la carte";
  }
  if (name && center) setWizardStep("regionSteps", 3);
  else if (name) setWizardStep("regionSteps", 2);
  else setWizardStep("regionSteps", 1);
}

function findCityAt(lat, lng) {
  return (
    catalog.cities.find(
      (c) => lat >= c.minLat && lat <= c.maxLat && lng >= c.minLng && lng <= c.maxLng
    ) || null
  );
}

function findRegionAt(lat, lng, cityId) {
  const regions = catalog.regions.filter((r) => !cityId || r.cityId === cityId);
  return (
    regions.find(
      (r) => lat >= r.minLat && lat <= r.maxLat && lng >= r.minLng && lng <= r.maxLng
    ) || null
  );
}

function showRouteToast(message) {
  const el = document.getElementById("routeToast");
  if (!el) return;
  el.hidden = false;
  el.textContent = message;
  clearTimeout(showRouteToast._t);
  showRouteToast._t = setTimeout(() => {
    el.hidden = true;
  }, 3500);
}

function syncRouteKindFromUi() {
  const sel = document.getElementById("routeKindSelect");
  routeKind = sel?.value === "highway" ? "highway" : "street";
}

function updateRouteWizard() {
  syncRouteKindFromUi();
  const countEl = document.getElementById("routePointCount");
  const hint = document.getElementById("streetPickHint");
  const saveBtn = document.getElementById("btnAddRoute");
  const n = draftPath.length;
  const nameOk = !!document.getElementById("routeName")?.value?.trim();
  const cityOk = !!routeCity?.value;

  if (countEl) {
    countEl.textContent =
      n === 0
        ? "0 point — clique la carte pour commencer"
        : n === 1
          ? "1 point — clique encore pour continuer la ligne"
          : `${n} points — tu peux enregistrer`;
  }
  if (hint) {
    const title = hint.querySelector("strong");
    if (title) {
      title.textContent =
        n < 2 ? "Clique sur la carte pour tracer" : "Tracé prêt";
    }
  }
  if (saveBtn) {
    saveBtn.disabled = !(n >= 2 && nameOk && cityOk);
  }
}

function armRouteDrawing() {
  disarmMapTools();
  streetPickMode = null;
  // Ne force plus le mode dessin : l’utilisateur clique « Activer le tracé »
  setDrawArmed(false);
  updateRouteWizard();
}

function addRoutePoint(latlng) {
  syncRouteKindFromUi();
  const lat = Number(latlng.lat);
  const lng = Number(latlng.lng);
  if (!Number.isFinite(lat) || !Number.isFinite(lng)) {
    throw new Error("Coordonnées invalides");
  }
  draftPath.push([lat, lng]);
  if (routePath) {
    routePath.value = draftPath
      .map(([a, b]) => `${a.toFixed(5)},${b.toFixed(5)}`)
      .join(" ; ");
  }
  const n = draftPath.length;
  const marker = L.circleMarker([lat, lng], {
    radius: 10,
    color: "#ffffff",
    fillColor: "#E76F51",
    fillOpacity: 1,
    weight: 3,
    interactive: false
  }).addTo(map);
  marker.bindTooltip(String(n), {
    permanent: true,
    direction: "right",
    offset: [8, 0],
    className: "point-tip",
    opacity: 1
  });
  draftMarkers.push(marker);
  if (draftLine) map.removeLayer(draftLine);
  draftLine = L.polyline(draftPath, {
    color: routeKind === "highway" ? "#3b5bdb" : "#0B6E4F",
    weight: 7,
    interactive: false
  }).addTo(map);
  updateRouteWizard();
  showRouteToast(`✓ Point ${n} placé`);
  console.log("[taxi] point", n, lat, lng);
}

function disarmMapTools() {
  drawing = false;
  streetPickMode = null;
  document.getElementById("btnPickStart")?.classList.remove("pick-active");
  document.getElementById("btnPickEnd")?.classList.remove("pick-active");
}

function setPlaceMarker(latlng, label) {
  if (placeMarker) map.removeLayer(placeMarker);
  placeMarker = L.circleMarker(latlng, {
    radius: 10,
    color: "#0B6E4F",
    fillColor: "#F4A261",
    fillOpacity: 0.95,
    weight: 3
  })
    .bindPopup(label)
    .addTo(map)
    .openPopup();
}

function setCityCenter(lat, lng, label) {
  const value = `${Number(lat).toFixed(5)},${Number(lng).toFixed(5)}`;
  const cityCenter = document.getElementById("cityCenter");
  if (cityCenter) cityCenter.value = value;
  setPlaceMarker([lat, lng], label || "Centre de ville choisi");
  updateCityStatus();
}

function setRegionCenter(lat, lng, label) {
  const value = `${Number(lat).toFixed(5)},${Number(lng).toFixed(5)}`;
  const regionCenter = document.getElementById("regionCenter");
  if (regionCenter) regionCenter.value = value;
  setPlaceMarker([lat, lng], label || "Centre de zone choisi");
  updateRegionStatus();
}

async function locatePlaceByName(query, kind) {
  const q = String(query || "").trim();
  if (q.length < 2) {
    alert("Écris d’abord le nom");
    return;
  }
  const hint =
    kind === "city"
      ? document.getElementById("cityStatusText")
      : document.getElementById("regionStatusText");
  if (hint) hint.textContent = `Recherche de « ${q} »…`;
  try {
    const url =
      `https://nominatim.openstreetmap.org/search?format=jsonv2&q=${encodeURIComponent(q + ", Tunisie")}` +
      `&countrycodes=tn&limit=5&addressdetails=1`;
    const res = await fetch(url, { headers: { Accept: "application/json" } });
    if (!res.ok) throw new Error("Recherche indisponible");
    const data = await res.json();
    if (!data?.length) {
      alert(`Aucun lieu trouvé pour « ${q} ». Zoome la carte et clique manuellement.`);
      if (hint) hint.textContent = "Pas trouvé — clique directement sur la carte";
      return;
    }
    const hit = data[0];
    const lat = Number(hit.lat);
    const lng = Number(hit.lon);
    const label = hit.display_name?.split(",")[0] || q;
    map.setView([lat, lng], 13);
    if (kind === "city") setCityCenter(lat, lng, `Centre · ${label}`);
    else setRegionCenter(lat, lng, `Centre · ${label}`);
  } catch (err) {
    alert(err.message || "Recherche impossible");
  }
}

function formatDate(value) {
  if (!value) return "—";
  const d = new Date(value);
  if (Number.isNaN(d.getTime())) return String(value);
  return d.toLocaleString("fr-TN", {
    dateStyle: "short",
    timeStyle: "medium"
  });
}

function userStatusBadge(u) {
  if (u.banned) return '<span class="badge badge-ban">Banni</span>';
  if (u.driverStatus === "pending") return '<span class="badge badge-demo">Chauffeur en attente</span>';
  if (u.demo) return '<span class="badge badge-demo">Demo</span>';
  if (u.role === "driver") return '<span class="badge badge-ok">chauffeur</span>';
  return `<span class="badge badge-ok">${u.role}</span>`;
}

function closeUserModal() {
  const modal = document.getElementById("userModal");
  if (modal) modal.hidden = true;
}

async function setDriverApproval(userId, approved) {
  const res = await fetch(`${API_BASE}/admin/users/${userId}/driver`, {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
      "X-Admin-Key": adminKey()
    },
    body: JSON.stringify({ approved })
  });
  const data = await res.json().catch(() => ({}));
  if (!res.ok) {
    alert(data.error || "Action impossible");
    return;
  }
  loadUsers();
}

async function setUserBanned(userId, banned) {
  let reason = "";
  if (banned) {
    const input = prompt("Motif du ban (optionnel) :", "Compte banni par l’administrateur");
    if (input === null) return;
    reason = input.trim();
  } else if (!confirm("Débannir cet utilisateur ?")) {
    return;
  }
  const res = await fetch(`${API_BASE}/admin/users/${userId}/ban`, {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
      "X-Admin-Key": adminKey()
    },
    body: JSON.stringify({ banned, reason: reason || undefined })
  });
  const data = await res.json().catch(() => ({}));
  if (!res.ok) {
    alert(data.error || "Action impossible");
    return;
  }
  await openUserProfile(userId);
  loadUsers();
}

async function openUserProfile(userId) {
  const modal = document.getElementById("userModal");
  const body = document.getElementById("userModalBody");
  const actions = document.getElementById("userModalActions");
  const title = document.getElementById("userModalTitle");
  const sub = document.getElementById("userModalSub");
  if (!modal || !body || !actions) return;

  modal.hidden = false;
  body.innerHTML = `<div class="empty">Chargement du profil…</div>`;
  actions.innerHTML = "";
  title.textContent = "Profil";
  sub.textContent = "";

  try {
    const res = await fetch(`${API_BASE}/admin/users/${userId}`, {
      headers: { "X-Admin-Key": adminKey() }
    });
    const data = await res.json();
    if (!res.ok) throw new Error(data.error || "Profil indisponible");
    const u = data.user;
    const locations = data.locations || [];
    title.textContent = `@${u.username}`;
    sub.textContent = `${u.name} · ${u.role}${u.banned ? " · banni" : ""}`;

    const lastPos =
      u.lastLat != null && u.lastLng != null
        ? `${Number(u.lastLat).toFixed(5)}, ${Number(u.lastLng).toFixed(5)}`
        : "—";

    body.innerHTML = `
      <div class="profile-grid">
        <div class="kv"><span>Nom</span><strong>${u.name || "—"}</strong></div>
        <div class="kv"><span>Username</span><strong>@${u.username || "—"}</strong></div>
        <div class="kv"><span>Téléphone</span><strong>${u.phone || "—"}</strong></div>
        <div class="kv"><span>Rôle</span><strong>${u.role || "—"}</strong></div>
        <div class="kv"><span>Statut</span><strong>${u.banned ? "Banni" : "Actif"}</strong></div>
        <div class="kv"><span>Créé le</span><strong>${formatDate(u.createdAt)}</strong></div>
        <div class="kv"><span>Dernière activité</span><strong>${formatDate(u.lastSeenAt)}</strong></div>
        <div class="kv"><span>Dernière position</span><strong>${lastPos}</strong></div>
        <div class="kv"><span>Points GPS</span><strong>${u.locationCount ?? locations.length}</strong></div>
        <div class="kv"><span>Motif ban</span><strong>${u.banReason || "—"}</strong></div>
      </div>
      <div>
        <div class="block-head" style="margin-bottom:8px">
          <h2 style="font-size:1rem;margin:0">Historique de localisation</h2>
          <span class="meta">${locations.length} point(s)</span>
        </div>
        <div class="history-box">
          ${
            locations.length
              ? locations
                  .map(
                    (l) => `<div class="history-row">
                      <div>
                        <strong>${Number(l.lat).toFixed(5)}, ${Number(l.lng).toFixed(5)}</strong>
                        <div class="meta">
                          <a href="https://www.openstreetmap.org/?mlat=${l.lat}&mlon=${l.lng}#map=16/${l.lat}/${l.lng}" target="_blank" rel="noopener">Voir sur carte</a>
                        </div>
                      </div>
                      <div class="meta">${formatDate(l.at)}</div>
                    </div>`
                  )
                  .join("")
              : `<div class="empty">Aucun historique GPS pour ce compte</div>`
          }
        </div>
      </div>`;

    const banBtn = u.banned
      ? `<button type="button" id="btnUnbanUser">Débannir</button>`
      : `<button type="button" class="danger" id="btnBanUser">Bannir</button>`;
    actions.innerHTML = `
      ${u.demo ? "" : banBtn}
      <button type="button" class="danger" id="btnDeleteUserProfile">Supprimer</button>
      <button type="button" class="ghost" data-close-modal>Fermer</button>
    `;
    document.getElementById("btnBanUser")?.addEventListener("click", () => setUserBanned(u.id, true));
    document.getElementById("btnUnbanUser")?.addEventListener("click", () => setUserBanned(u.id, false));
    document.getElementById("btnDeleteUserProfile")?.addEventListener("click", async () => {
      if (!confirm("Supprimer définitivement cet utilisateur ?")) return;
      await fetch(`${API_BASE}/admin/users/${u.id}`, {
        method: "DELETE",
        headers: { "X-Admin-Key": adminKey() }
      });
      closeUserModal();
      loadUsers();
    });
  } catch (err) {
    body.innerHTML = `<div class="empty">${err.message || "Erreur profil"}</div>`;
  }
}

async function loadUsers() {
  const el = document.getElementById("usersList");
  if (!el) return;
  try {
    const res = await fetch(`${API_BASE}/admin/users`, {
      headers: { "X-Admin-Key": adminKey() }
    });
    const data = await res.json();
    const users = data.users || [];
    const statUsers = document.getElementById("statUsers");
    if (statUsers) statUsers.textContent = String(users.length);
    el.innerHTML =
      users
        .map(
          (u) => `<div class="card">
            <div class="card-top">
              <div>
                <strong>@${u.username}</strong>
                <div class="meta">${u.name}</div>
              </div>
              ${userStatusBadge(u)}
            </div>
            <div class="meta" style="margin-top:8px">Tél · ${u.phone} · ${u.locationCount || 0} GPS</div>
            <div class="actions">
              <button type="button" data-view-user="${u.id}">Profil</button>
              ${
                u.driverStatus === "pending"
                  ? `<button type="button" data-approve-driver="${u.id}">Valider chauffeur</button>
                     <button type="button" class="danger" data-reject-driver="${u.id}">Refuser</button>`
                  : ""
              }
              ${
                u.demo
                  ? ""
                  : u.banned
                    ? `<button type="button" data-unban-user="${u.id}">Débannir</button>`
                    : `<button type="button" class="danger" data-ban-user="${u.id}">Bannir</button>`
              }
              <button type="button" data-del-user="${u.id}" class="danger">Supprimer</button>
            </div>
          </div>`
        )
        .join("") || `<div class="empty">Aucun utilisateur pour l’instant</div>`;

    el.querySelectorAll("[data-view-user]").forEach((btn) => {
      btn.addEventListener("click", () => openUserProfile(btn.dataset.viewUser));
    });
    el.querySelectorAll("[data-approve-driver]").forEach((btn) => {
      btn.addEventListener("click", () => setDriverApproval(btn.dataset.approveDriver, true));
    });
    el.querySelectorAll("[data-reject-driver]").forEach((btn) => {
      btn.addEventListener("click", () => setDriverApproval(btn.dataset.rejectDriver, false));
    });
    el.querySelectorAll("[data-ban-user]").forEach((btn) => {
      btn.addEventListener("click", () => setUserBanned(btn.dataset.banUser, true));
    });
    el.querySelectorAll("[data-unban-user]").forEach((btn) => {
      btn.addEventListener("click", () => setUserBanned(btn.dataset.unbanUser, false));
    });
    el.querySelectorAll("[data-del-user]").forEach((btn) => {
      btn.addEventListener("click", async () => {
        if (!confirm("Supprimer cet utilisateur ?")) return;
        await fetch(`${API_BASE}/admin/users/${btn.dataset.delUser}`, {
          method: "DELETE",
          headers: { "X-Admin-Key": adminKey() }
        });
        loadUsers();
      });
    });
  } catch {
    el.innerHTML = `<p class="hint">API users indisponible</p>`;
  }
}

async function loadOtps() {
  const el = document.getElementById("otpsList");
  if (!el) return;
  try {
    const res = await fetch(`${API_BASE}/admin/otps`, {
      headers: { "X-Admin-Key": adminKey() }
    });
    const data = await res.json();
    const status = document.getElementById("otpSmsStatus");
    if (status) {
      status.textContent = data.smsConfigured
        ? "SMS Twilio actif — le code part sur le téléphone"
        : "SMS inactif — le code s’affiche ici (pas d’envoi téléphone tant que Twilio n’est pas configuré)";
    }
    const otps = data.otps || [];
    el.innerHTML =
      otps
        .map(
          (o) => `<div class="card">
            <div class="card-top">
              <div>
                <strong>${o.phone}</strong>
                <div class="meta">@${o.username} · ${o.name}</div>
              </div>
              <span class="badge badge-demo">OTP ${o.code}</span>
            </div>
            <div class="meta" style="margin-top:8px">Expire dans ${o.expiresInSec}s</div>
          </div>`
        )
        .join("") || `<div class="empty">Aucun code en attente</div>`;
  } catch {
    el.innerHTML = `<div class="empty">API OTP indisponible</div>`;
  }
}

function fillCitySelects() {
  const prevRouteCity = routeCity.value;
  const prevRegionCity = regionCity.value;
  const options = catalog.cities
    .map((c) => `<option value="${c.id}">${c.name}</option>`)
    .join("");
  routeCity.innerHTML =
    options || `<option value="">Ajoute d’abord une ville</option>`;
  regionCity.innerHTML = options;
  if (prevRouteCity && [...routeCity.options].some((o) => o.value === prevRouteCity)) {
    routeCity.value = prevRouteCity;
  } else if (catalog.cities[0]) {
    routeCity.value = catalog.cities[0].id;
  }
  if (prevRegionCity && [...regionCity.options].some((o) => o.value === prevRegionCity)) {
    regionCity.value = prevRegionCity;
  }
}

function fillRegionSelect() {
  const cityId = routeCity.value || catalog.cities[0]?.id;
  const regions = catalog.regions.filter((r) => r.cityId === cityId);
  routeRegion.innerHTML =
    regions.map((r) => `<option value="${r.id}">${r.name}</option>`).join("") ||
    `<option value="">(aucune région)</option>`;
}

const VIEW_META = {
  overview: {
    section: "Tableau de bord",
    title: "Vue d’ensemble",
    subtitle: "Résumé clair — une section = une tâche",
    map: false
  },
  users: {
    section: "Comptes app",
    title: "Utilisateurs",
    subtitle: "Uniquement les comptes de l’application",
    map: false
  },
  otp: {
    section: "Comptes app",
    title: "Codes OTP",
    subtitle: "Codes SMS en attente — séparés des utilisateurs",
    map: false
  },
  cities: {
    section: "Réseau · étape 1",
    title: "Villes",
    subtitle: "Nom → clic centre sur la carte → enregistrer",
    map: true,
    mapLabel: "Carte — villes",
    mapHint: "Clique le centre de la nouvelle ville"
  },
  regions: {
    section: "Réseau · étape 2",
    title: "Zones",
    subtitle: "Nom → clic centre sur la carte → enregistrer",
    map: true,
    mapLabel: "Carte — zones",
    mapHint: "Clique le centre de la nouvelle zone"
  },
  routes: {
    section: "Réseau · étape 3",
    title: "Lignes taxi",
    subtitle: "Départ → arrivée → aperçu → enregistrer",
    map: true,
    mapLabel: "Carte — lignes taxi",
    mapHint: "Le trajet s’affiche après « Voir le trajet »"
  },
  catalog: {
    section: "Données",
    title: "Import / Export",
    subtitle: "Sauvegarde du catalogue JSON uniquement",
    map: false
  }
};

function showView(viewId) {
  const meta = VIEW_META[viewId] || VIEW_META.overview;
  document.querySelectorAll(".nav-item").forEach((b) => {
    b.classList.toggle("active", b.dataset.view === viewId);
  });
  document.querySelectorAll(".view-panel").forEach((p) => {
    p.classList.toggle("active", p.dataset.view === viewId);
  });
  const section = document.getElementById("viewSection");
  const title = document.getElementById("viewTitle");
  const subtitle = document.getElementById("viewSubtitle");
  if (section) section.textContent = meta.section || "Administration";
  if (title) title.textContent = meta.title;
  if (subtitle) subtitle.textContent = meta.subtitle;

  const mapWrap = document.getElementById("mapWrap");
  const layout = document.getElementById("mainLayout");
  const mapLabel = document.getElementById("mapLabel");
  const mapHint = document.getElementById("mapHint");
  if (mapWrap) mapWrap.classList.toggle("is-hidden", !meta.map);
  if (layout) layout.classList.toggle("map-hidden", !meta.map);
  if (mapLabel) mapLabel.textContent = meta.mapLabel || "Carte";
  if (mapHint) mapHint.textContent = meta.mapHint || "";
  if (meta.map) {
    refreshMapSize();
    document.getElementById("mapWrap")?.scrollIntoView({ behavior: "smooth", block: "nearest" });
  }
  if (viewId === "users") loadUsers();
  if (viewId === "otp") loadOtps();
  if (viewId === "overview") updateOverviewStats();
  if (viewId === "cities") {
    disarmMapTools();
    updateCityStatus();
  }
  if (viewId === "regions") {
    disarmMapTools();
    updateRegionStatus();
  }
  if (viewId === "routes") {
    armRouteDrawing();
    refreshMapSize();
  }
}

function updateOverviewStats() {
  const set = (id, n) => {
    const el = document.getElementById(id);
    if (el) el.textContent = String(n);
  };
  set("statCities", catalog.cities.length);
  set("statRegions", catalog.regions.length);
  set("statRoutes", catalog.routes.length);
}

function render() {
  fillCitySelects();
  fillRegionSelect();
  updateOverviewStats();

  citiesList.innerHTML =
    catalog.cities
      .map((c) => {
        const nReg = catalog.regions.filter((r) => r.cityId === c.id).length;
        const nRoute = catalog.routes.filter((r) => r.cityId === c.id).length;
        return `
      <div class="card">
        <div class="card-top">
          <div>
            <strong>${c.name}</strong>
            <div class="meta">id · ${c.id}</div>
          </div>
          <span class="badge ${c.enabled !== false ? "badge-ok" : "badge-off"}">${
            c.enabled !== false ? "Ouverte" : "Fermée"
          }</span>
        </div>
        <div class="meta" style="margin-top:8px">${nReg} région(s) · ${nRoute} ligne(s)</div>
        <div class="actions">
          <button type="button" data-focus="${c.id}">Voir sur carte</button>
          <button type="button" class="danger" data-del-city="${c.id}">Supprimer</button>
        </div>
      </div>`;
      })
      .join("") || `<div class="empty">Aucune ville — utilise le formulaire ci-dessous</div>`;

  const selectedCity = routeCity.value || catalog.cities[0]?.id;
  const regions = catalog.regions.filter((r) => r.cityId === selectedCity);
  regionsList.innerHTML =
    regions
      .map((r) => {
        const nRoute = catalog.routes.filter((x) => x.regionId === r.id).length;
        return `
      <div class="card">
        <div class="card-top">
          <div>
            <strong>${r.name}</strong>
            <div class="meta">id · ${r.id}</div>
          </div>
          <span class="badge badge-ok">${nRoute} ligne(s)</span>
        </div>
        <div class="actions">
          <button type="button" data-focus-region="${r.id}">Voir sur carte</button>
          <button type="button" class="danger" data-del-region="${r.id}">Supprimer</button>
        </div>
      </div>`;
      })
      .join("") || `<div class="empty">Aucune région pour cette ville</div>`;

  const routes = selectedCity
    ? catalog.routes.filter((r) => r.cityId === selectedCity)
    : catalog.routes;
  routesList.innerHTML =
    routes
      .map((r) => {
        const cityName = catalog.cities.find((c) => c.id === r.cityId)?.name || r.cityId;
        const isHighway = r.kind === "highway";
        return `
      <div class="card">
        <div class="card-top">
          <div>
            <strong>${r.name}</strong>
            <div class="meta">${cityName} · ${(r.path || []).length} pts</div>
          </div>
          <span class="badge ${isHighway ? "badge-highway" : "badge-ok"}">${
            isHighway ? "Autoroute" : "Rue"
          }</span>
        </div>
        <div class="actions">
          <button type="button" data-focus-route="${r.id}">Voir</button>
          <button type="button" class="danger" data-del-route="${r.id}">Supprimer</button>
        </div>
      </div>`;
      })
      .join("") || `<div class="empty">Aucune ligne — 2 clics sur la carte pour en créer</div>`;

  drawRoutesOnMap();
}

function nameLabel(text, kind) {
  return L.divIcon({
    className: `map-name-label ${kind}`,
    html: `<span>${text}</span>`,
    iconSize: [0, 0],
    iconAnchor: [0, 0]
  });
}

function centerOfBounds(minLat, maxLat, minLng, maxLng) {
  return [(minLat + maxLat) / 2, (minLng + maxLng) / 2];
}

function drawRoutesOnMap() {
  routeLayers.forEach((l) => map.removeLayer(l));
  labelLayers.forEach((l) => map.removeLayer(l));
  routeLayers = [];
  labelLayers = [];

  catalog.routes.forEach((r) => {
    if (!r.path?.length) return;
    const latlngs = r.path.map(([lat, lng]) => [lat, lng]);
    const isHighway = r.kind === "highway";
    const line = L.polyline(latlngs, {
      color: isHighway ? "#3b5bdb" : "#0B6E4F",
      weight: isHighway ? 6 : 5,
      interactive: false
    }).bindPopup(`${isHighway ? "Autoroute" : "Rue"} : ${r.name}`);
    line.addTo(map);
    routeLayers.push(line);
  });

  catalog.cities.forEach((c) => {
    const bounds = [
      [c.minLat, c.minLng],
      [c.maxLat, c.maxLng]
    ];
    const rect = L.rectangle(bounds, {
      color: "#0B6E4F",
      weight: 1,
      dashArray: "4 4",
      fillOpacity: 0.03,
      interactive: false
    }).addTo(map);
    routeLayers.push(rect);

    const [lat, lng] = centerOfBounds(c.minLat, c.maxLat, c.minLng, c.maxLng);
    const label = L.marker([lat, lng], {
      icon: nameLabel(c.name, "city"),
      interactive: false,
      keyboard: false
    }).addTo(map);
    labelLayers.push(label);
  });

  catalog.regions.forEach((r) => {
    const ring =
      r.polygon?.length >= 3
        ? r.polygon
        : [
            [r.minLat, r.minLng],
            [r.minLat, r.maxLng],
            [r.maxLat, r.maxLng],
            [r.maxLat, r.minLng]
          ];
    const poly = L.polygon(ring, {
      color: "#E76F51",
      weight: 2,
      dashArray: "2 4",
      fillOpacity: 0.08,
      interactive: false
    }).addTo(map);
    routeLayers.push(poly);

    const [lat, lng] = centerOfBounds(r.minLat, r.maxLat, r.minLng, r.maxLng);
    const label = L.marker([lat, lng], {
      icon: nameLabel(r.name, "region"),
      interactive: false,
      keyboard: false
    }).addTo(map);
    labelLayers.push(label);
  });
}

async function reverseGeocode(lat, lng) {
  try {
    const url =
      `https://nominatim.openstreetmap.org/reverse?format=jsonv2&lat=${lat}&lon=${lng}` +
      `&zoom=18&addressdetails=1`;
    const res = await fetch(url, {
      headers: { Accept: "application/json" }
    });
    if (!res.ok) return null;
    const data = await res.json();
    const a = data.address || {};
    const street =
      a.road || a.pedestrian || a.residential || a.suburb || a.neighbourhood || null;
    const place = [street, a.city || a.town || a.village || a.county]
      .filter(Boolean)
      .join(", ");
    return { street, label: place || data.display_name || `${lat.toFixed(5)}, ${lng.toFixed(5)}` };
  } catch {
    return null;
  }
}

function setStreetPickMode(mode) {
  streetPickMode = mode;
  drawing = false;
  document.getElementById("btnPickStart")?.classList.toggle("pick-active", mode === "start");
  document.getElementById("btnPickEnd")?.classList.toggle("pick-active", mode === "end");
  updateRouteWizard();
}

function syncRoutePathFromStreetEnds() {
  if (!streetStart || !streetEnd) return;
  routePath.value =
    `${streetStart.lat.toFixed(5)},${streetStart.lng.toFixed(5)} ; ` +
    `${streetEnd.lat.toFixed(5)},${streetEnd.lng.toFixed(5)}`;
  draftPath = [
    [streetStart.lat, streetStart.lng],
    [streetEnd.lat, streetEnd.lng]
  ];
  if (draftLine) map.removeLayer(draftLine);
  draftLine = L.polyline(draftPath, { color: "#F4A261", weight: 4, dashArray: "6 6" }).addTo(map);

  const nameInput = document.getElementById("routeName");
  if (nameInput && !nameInput.value.trim() && streetStart.name && streetEnd.name) {
    nameInput.value = `${streetStart.name} → ${streetEnd.name}`;
  }
}

async function placeStreetEndpoint(which, latlng) {
  const geo = await reverseGeocode(latlng.lat, latlng.lng);
  const point = {
    lat: latlng.lat,
    lng: latlng.lng,
    name: geo?.street || geo?.label || "Point"
  };
  const color = which === "start" ? "#0B6E4F" : "#E76F51";
  const label = which === "start" ? "A · Début" : "B · Fin";

  if (which === "start") {
    streetStart = point;
    if (streetStartMarker) map.removeLayer(streetStartMarker);
    streetStartMarker = L.circleMarker(latlng, {
      radius: 8,
      color,
      fillColor: color,
      fillOpacity: 0.9,
      weight: 2
    })
      .bindPopup(`<strong>${label}</strong><br>${point.name}`)
      .addTo(map)
      .openPopup();
  } else {
    streetEnd = point;
    if (streetEndMarker) map.removeLayer(streetEndMarker);
    streetEndMarker = L.circleMarker(latlng, {
      radius: 8,
      color,
      fillColor: color,
      fillOpacity: 0.9,
      weight: 2
    })
      .bindPopup(`<strong>${label}</strong><br>${point.name}`)
      .addTo(map)
      .openPopup();
  }

  syncRoutePathFromStreetEnds();
  updateRouteWizard();
  if (streetStart && streetEnd) {
    streetPickMode = null;
    await autoCreateRouteFromEnds();
  } else if (which === "start") {
    setStreetPickMode("end");
  }
}

async function autoCreateRouteFromEnds() {
  if (!streetStart || !streetEnd || routeSaving) return;
  routeSaving = true;
  updateRouteWizard();

  const midLat = (streetStart.lat + streetEnd.lat) / 2;
  const midLng = (streetStart.lng + streetEnd.lng) / 2;
  let cityId = routeCity.value;
  if (!cityId) {
    const detected =
      findCityAt(streetStart.lat, streetStart.lng) ||
      findCityAt(streetEnd.lat, streetEnd.lng) ||
      findCityAt(midLat, midLng);
    cityId = detected?.id || catalog.cities[0]?.id || "";
    if (cityId) routeCity.value = cityId;
  }
  if (!cityId) {
    routeSaving = false;
    alert("Ajoute d’abord une ville, puis recrée la ligne.");
    clearDraft();
    return;
  }

  fillRegionSelect();
  const region =
    findRegionAt(midLat, midLng, cityId) ||
    findRegionAt(streetStart.lat, streetStart.lng, cityId);
  const regionId = region?.id || routeRegion.value || "";
  if (regionId) routeRegion.value = regionId;

  const kindLabel = routeKind === "highway" ? "Autoroute" : "Rue";
  const name =
    streetStart.name && streetEnd.name
      ? `${streetStart.name} → ${streetEnd.name}`
      : `${kindLabel} ${new Date().toLocaleTimeString("fr-TN", { hour: "2-digit", minute: "2-digit" })}`;
  document.getElementById("routeName").value = name;

  try {
    const path = await snapToRoads(
      [
        [streetStart.lat, streetStart.lng],
        [streetEnd.lat, streetEnd.lng]
      ],
      routeKind
    );
    draftPath = path;
    if (routePath) {
      routePath.value = path.map(([lat, lng]) => `${lat.toFixed(5)},${lng.toFixed(5)}`).join(" ; ");
    }
    if (draftLine) map.removeLayer(draftLine);
    draftLine = L.polyline(path, {
      color: routeKind === "highway" ? "#3b5bdb" : "#F4A261",
      weight: routeKind === "highway" ? 6 : 5
    }).addTo(map);
    map.fitBounds(draftLine.getBounds().pad(0.15));

    catalog.routes.push({
      id: uniqueId(`${cityId}_${slugify(name)}`, catalog.routes.map((r) => r.id)),
      cityId,
      regionId,
      name,
      description: `${kindLabel} · ${name}`,
      kind: routeKind,
      path
    });
    saveCatalog();
    showRouteToast(`✓ ${kindLabel} créée : ${name}`);
    // Prépare la prochaine ligne
    setTimeout(() => {
      clearDraft();
      routeSaving = false;
      updateRouteWizard();
    }, 600);
  } catch (err) {
    routeSaving = false;
    alert("Impossible de créer le trajet : " + (err.message || err));
    updateRouteWizard();
    setStreetPickMode("start");
  }
}

async function searchMapPlaces(query) {
  const q = String(query || "").trim();
  const box = document.getElementById("mapSearchResults");
  if (!box) return;
  if (q.length < 2) {
    box.hidden = true;
    box.innerHTML = "";
    return;
  }

  // D’abord catalogue local (villes / régions)
  const localHits = [];
  catalog.cities.forEach((c) => {
    if (c.name.toLowerCase().includes(q.toLowerCase()) || c.id.includes(q.toLowerCase())) {
      localHits.push({
        kind: "Ville",
        title: c.name,
        subtitle: `id · ${c.id}`,
        lat: (c.minLat + c.maxLat) / 2,
        lng: (c.minLng + c.maxLng) / 2,
        zoom: 12
      });
    }
  });
  catalog.regions.forEach((r) => {
    if (r.name.toLowerCase().includes(q.toLowerCase()) || r.id.includes(q.toLowerCase())) {
      localHits.push({
        kind: "Zone",
        title: r.name,
        subtitle: `région · ${r.id}`,
        lat: (r.minLat + r.maxLat) / 2,
        lng: (r.minLng + r.maxLng) / 2,
        zoom: 13
      });
    }
  });

  let remote = [];
  try {
    const url =
      `https://nominatim.openstreetmap.org/search?format=jsonv2&q=${encodeURIComponent(q)}` +
      `&countrycodes=tn&limit=6&addressdetails=1`;
    const res = await fetch(url, { headers: { Accept: "application/json" } });
    if (res.ok) {
      const data = await res.json();
      remote = (data || []).map((d) => ({
        kind: d.type === "road" || d.class === "highway" ? "Rue" : "Lieu",
        title: d.display_name.split(",")[0],
        subtitle: d.display_name,
        lat: Number(d.lat),
        lng: Number(d.lon),
        zoom: d.type === "road" || d.class === "highway" ? 16 : 14
      }));
    }
  } catch {
    /* ignore */
  }

  const hits = [...localHits, ...remote].slice(0, 10);
  if (!hits.length) {
    box.hidden = false;
    box.innerHTML = `<button type="button" disabled>Aucun résultat</button>`;
    return;
  }

  box.hidden = false;
  box.innerHTML = hits
    .map(
      (h, i) => `<button type="button" data-hit="${i}">
        <strong>${h.kind} · ${h.title}</strong>
        <span class="meta">${h.subtitle}</span>
      </button>`
    )
    .join("");

  box.querySelectorAll("[data-hit]").forEach((btn) => {
    btn.addEventListener("click", () => {
      const h = hits[Number(btn.dataset.hit)];
      if (!h) return;
      map.setView([h.lat, h.lng], h.zoom);
      L.popup().setLatLng([h.lat, h.lng]).setContent(`<strong>${h.title}</strong><br>${h.subtitle}`).openOn(map);
      box.hidden = true;
    });
  });
}

function parseCenter(text) {
  const parts = text.split(",").map((s) => s.trim());
  if (parts.length !== 2) return null;
  const lat = Number(parts[0]);
  const lng = Number(parts[1]);
  if (Number.isNaN(lat) || Number.isNaN(lng)) return null;
  return { lat, lng };
}

function parsePath(text) {
  return text
    .split(/[;\n]/)
    .map((s) => s.trim())
    .filter(Boolean)
    .map((line) => {
      const [a, b] = line.split(",").map((s) => s.trim());
      const lat = Number(a);
      const lng = Number(b);
      if (Number.isNaN(lat) || Number.isNaN(lng)) return null;
      return [lat, lng];
    })
    .filter(Boolean);
}

function clearDraft() {
  draftPath = [];
  if (draftLine) {
    map.removeLayer(draftLine);
    draftLine = null;
  }
  draftMarkers.forEach((m) => map.removeLayer(m));
  draftMarkers = [];
  if (routePath) routePath.value = "";
  streetStart = null;
  streetEnd = null;
  if (streetStartMarker) {
    map.removeLayer(streetStartMarker);
    streetStartMarker = null;
  }
  if (streetEndMarker) {
    map.removeLayer(streetEndMarker);
    streetEndMarker = null;
  }
  streetPickMode = null;
  updateRouteWizard();
}

document.getElementById("btnAddCity").onclick = () => {
  const name = document.getElementById("cityName").value.trim();
  const center = parseCenter(document.getElementById("cityCenter").value.trim());
  if (!name) {
    alert("Écris le nom de la ville");
    return;
  }
  if (!center) {
    alert("Clique le centre de la ville sur la carte");
    return;
  }
  const id = uniqueId(slugify(name), catalog.cities.map((c) => c.id));
  document.getElementById("cityId").value = id;
  const delta = 0.1;
  catalog.cities.push({
    id,
    name,
    minLat: center.lat - delta,
    maxLat: center.lat + delta,
    minLng: center.lng - delta,
    maxLng: center.lng + delta,
    enabled: true
  });
  saveCatalog();
  map.setView([center.lat, center.lng], 12);
  document.getElementById("cityName").value = "";
  document.getElementById("cityCenter").value = "";
  document.getElementById("cityId").value = "";
  if (placeMarker) {
    map.removeLayer(placeMarker);
    placeMarker = null;
  }
  updateCityStatus();
};

document.getElementById("btnAddRegion").onclick = () => {
  const cityId = regionCity.value;
  const name = document.getElementById("regionName").value.trim();
  const center = parseCenter(document.getElementById("regionCenter").value.trim());
  const sizeEl = document.getElementById("regionSize");
  const delta = Number(sizeEl?.value || document.getElementById("regionDelta").value) || 0.04;
  if (!cityId) {
    alert("Choisis une ville");
    return;
  }
  if (!name) {
    alert("Écris le nom de la zone");
    return;
  }
  if (!center) {
    alert("Clique le centre de la zone sur la carte");
    return;
  }
  const id = uniqueId(
    `${cityId}_${slugify(name)}`,
    catalog.regions.map((r) => r.id)
  );
  document.getElementById("regionId").value = id;
  const polygon = [];
  for (let i = 0; i < 8; i++) {
    const a = (Math.PI * 2 * i) / 8;
    const rx = delta * (0.85 + 0.15 * Math.cos(a * 3));
    const ry = delta * (0.85 + 0.15 * Math.sin(a * 2));
    polygon.push([center.lat + ry * Math.sin(a), center.lng + rx * Math.cos(a)]);
  }
  polygon.push(polygon[0]);
  const lats = polygon.map((p) => p[0]);
  const lngs = polygon.map((p) => p[1]);
  catalog.regions.push({
    id,
    cityId,
    name,
    minLat: Math.min(...lats),
    maxLat: Math.max(...lats),
    minLng: Math.min(...lngs),
    maxLng: Math.max(...lngs),
    polygon,
    enabled: true
  });
  saveCatalog();
  map.fitBounds([
    [center.lat - delta, center.lng - delta],
    [center.lat + delta, center.lng + delta]
  ]);
  document.getElementById("regionName").value = "";
  document.getElementById("regionCenter").value = "";
  document.getElementById("regionId").value = "";
  updateRegionStatus();
};

document.getElementById("btnClearPath")?.addEventListener("click", () => {
  routeSaving = false;
  clearDraft();
  const toast = document.getElementById("routeToast");
  if (toast) toast.hidden = true;
  showRouteToast("Tracé effacé");
});

document.getElementById("btnToggleDraw")?.addEventListener("click", () => {
  setDrawArmed(!drawArmed);
  refreshMapSize();
  if (drawArmed) showRouteToast("Mode tracé ON — clique la carte");
  else showRouteToast("Mode tracé OFF");
});

document.getElementById("btnAddCenterPoint")?.addEventListener("click", () => {
  if (activeMapView() !== "routes") {
    showView("routes");
  }
  setDrawArmed(true);
  const c = map.getCenter();
  addRoutePoint(c);
});

document.getElementById("btnPickStart")?.addEventListener("click", () => {
  drawing = false;
  setStreetPickMode("start");
});

document.getElementById("btnPickEnd")?.addEventListener("click", () => {
  drawing = false;
  if (!streetStart) {
    setStreetPickMode("start");
    return;
  }
  setStreetPickMode("end");
});

document.getElementById("cityName")?.addEventListener("input", updateCityStatus);
document.getElementById("regionName")?.addEventListener("input", updateRegionStatus);
document.getElementById("regionSize")?.addEventListener("change", updateRegionStatus);
document.getElementById("routeName")?.addEventListener("input", updateRouteWizard);
document.getElementById("routeKindSelect")?.addEventListener("change", () => {
  syncRouteKindFromUi();
  if (draftLine) {
    draftLine.setStyle({
      color: routeKind === "highway" ? "#3b5bdb" : "#0B6E4F",
      weight: routeKind === "highway" ? 6 : 5
    });
  }
  updateRouteWizard();
});
document.getElementById("btnLocateCity")?.addEventListener("click", () => {
  locatePlaceByName(document.getElementById("cityName")?.value, "city");
});
document.getElementById("btnLocateRegion")?.addEventListener("click", () => {
  const name = document.getElementById("regionName")?.value;
  const cityId = document.getElementById("regionCity")?.value;
  const cityName = catalog.cities.find((c) => c.id === cityId)?.name || "";
  locatePlaceByName(name ? `${name} ${cityName}` : cityName, "region");
});
document.getElementById("cityName")?.addEventListener("keydown", (e) => {
  if (e.key === "Enter") {
    e.preventDefault();
    locatePlaceByName(e.target.value, "city");
  }
});

document.getElementById("mapSearchForm")?.addEventListener("submit", (e) => {
  e.preventDefault();
  const q = document.getElementById("mapSearchInput")?.value || "";
  searchMapPlaces(q);
});

async function geocodeTunisia(query) {
  const q = String(query || "").trim();
  if (q.length < 2) throw new Error("Écris un lieu");
  const url =
    `https://nominatim.openstreetmap.org/search?format=jsonv2&q=${encodeURIComponent(q + ", Tunisie")}` +
    `&countrycodes=tn&limit=1`;
  const res = await fetch(url, { headers: { Accept: "application/json" } });
  if (!res.ok) throw new Error("Recherche lieu indisponible");
  const data = await res.json();
  if (!data?.length) throw new Error(`Lieu introuvable : ${q}`);
  return {
    name: data[0].display_name.split(",")[0],
    lat: Number(data[0].lat),
    lng: Number(data[0].lon)
  };
}

document.getElementById("btnPreviewRoute")?.addEventListener("click", async () => {
  syncRouteKindFromUi();
  const fromQ = document.getElementById("routeFrom")?.value || "";
  const toQ = document.getElementById("routeTo")?.value || "";
  const btn = document.getElementById("btnPreviewRoute");
  if (btn) {
    btn.disabled = true;
    btn.textContent = "Calcul du trajet…";
  }
  try {
    const from = await geocodeTunisia(fromQ);
    const to = await geocodeTunisia(toQ);
    const path = await snapToRoads(
      [
        [from.lat, from.lng],
        [to.lat, to.lng]
      ],
      routeKind
    );
    draftPath = path;
    if (routePath) {
      routePath.value = path.map(([lat, lng]) => `${lat.toFixed(5)},${lng.toFixed(5)}`).join(" ; ");
    }
    if (draftLine) map.removeLayer(draftLine);
    draftLine = L.polyline(path, {
      color: routeKind === "highway" ? "#3b5bdb" : "#0B6E4F",
      weight: 6,
      interactive: false
    }).addTo(map);
    map.fitBounds(draftLine.getBounds().pad(0.15));
    const nameInput = document.getElementById("routeName");
    if (nameInput && !nameInput.value.trim()) {
      nameInput.value = `${from.name} → ${to.name}`;
    }
    const cityHit = findCityAt(from.lat, from.lng) || findCityAt(to.lat, to.lng);
    if (cityHit && routeCity) routeCity.value = cityHit.id;
    const saveBtn = document.getElementById("btnAddRoute");
    if (saveBtn) saveBtn.disabled = false;
    showRouteToast("Trajet prêt — enregistre si c’est bon");
  } catch (err) {
    alert(err.message || "Impossible de calculer le trajet");
  } finally {
    if (btn) {
      btn.disabled = false;
      btn.textContent = "Voir le trajet";
    }
  }
});

document.getElementById("btnAddRoute").onclick = () => {
  syncRouteKindFromUi();
  const cityId = routeCity.value || catalog.cities[0]?.id || "";
  let name = document.getElementById("routeName")?.value?.trim() || "";
  if (draftPath.length < 2) {
    alert("Clique d’abord « Voir le trajet »");
    return;
  }
  if (!name) {
    name =
      `${document.getElementById("routeFrom")?.value || "Départ"} → ` +
      `${document.getElementById("routeTo")?.value || "Arrivée"}`;
  }
  const mid = draftPath[Math.floor(draftPath.length / 2)];
  const region = findRegionAt(mid[0], mid[1], cityId);
  const kindLabel = routeKind === "highway" ? "Autoroute" : "Rue";
  catalog.routes.push({
    id: uniqueId(`${cityId || "tn"}_${slugify(name)}`, catalog.routes.map((r) => r.id)),
    cityId,
    regionId: region?.id || "",
    name,
    description: `${kindLabel} · ${name}`,
    kind: routeKind,
    path: draftPath.map(([lat, lng]) => [lat, lng])
  });
  saveCatalog();
  showRouteToast(`✓ Ligne enregistrée : ${name}`);
  document.getElementById("routeName").value = "";
  const fromEl = document.getElementById("routeFrom");
  const toEl = document.getElementById("routeTo");
  if (fromEl) fromEl.value = "";
  if (toEl) toEl.value = "";
  clearDraft();
  const saveBtn = document.getElementById("btnAddRoute");
  if (saveBtn) saveBtn.disabled = true;
};

/** Colle le tracé au réseau routier (voiture / autoroute) via OSRM. */
async function snapToRoads(waypoints, kind = "street") {
  const coords = waypoints.map(([lat, lng]) => `${lng},${lat}`).join(";");
  // driving suit les routes + autoroutes ; pour autoroute on garde le profil voiture
  // (OSRM public choisit souvent l’A1/A3 sur les longs trajets)
  let url =
    `https://router.project-osrm.org/route/v1/driving/${coords}` +
    `?overview=full&geometries=geojson&steps=false`;
  if (kind === "highway") {
    // Évite les ferries / chemins trop locaux quand possible
    url += "&exclude=ferry";
  }
  const res = await fetch(url);
  if (!res.ok) throw new Error("OSRM HTTP " + res.status);
  const data = await res.json();
  if (data.code !== "Ok" || !data.routes?.[0]?.geometry?.coordinates?.length) {
    throw new Error(data.message || data.code || "itinéraire introuvable");
  }
  const all = data.routes[0].geometry.coordinates.map(([lng, lat]) => [lat, lng]);
  const maxPts = kind === "highway" ? 80 : 120;
  const step = Math.max(1, Math.floor(all.length / maxPts));
  const out = [];
  for (let i = 0; i < all.length; i += step) out.push(all[i]);
  const last = all[all.length - 1];
  const prev = out[out.length - 1];
  if (!prev || prev[0] !== last[0] || prev[1] !== last[1]) out.push(last);
  return out;
}

function exportCatalog() {
  const blob = new Blob([JSON.stringify(catalog, null, 2)], { type: "application/json" });
  const url = URL.createObjectURL(blob);
  const a = document.createElement("a");
  a.href = url;
  a.download = "taxi_groupe_catalog.json";
  a.click();
  URL.revokeObjectURL(url);
}

async function importCatalogFile(file) {
  if (!file) return;
  try {
    const text = await file.text();
    const data = JSON.parse(text);
    if (!Array.isArray(data.cities) || !Array.isArray(data.routes)) {
      throw new Error("Format invalide");
    }
    catalog = normalizeCatalog(data);
    saveCatalog();
  } catch (err) {
    alert(err.message || "Import impossible");
  }
}

document.getElementById("btnExport").onclick = exportCatalog;
document.getElementById("btnExport2")?.addEventListener("click", exportCatalog);
document.getElementById("fileImport").onchange = (e) => importCatalogFile(e.target.files?.[0]);
document.getElementById("fileImport2")?.addEventListener("change", (e) => importCatalogFile(e.target.files?.[0]));

document.getElementById("mainNav")?.addEventListener("click", (e) => {
  const btn = e.target.closest("[data-view]");
  if (!btn) return;
  showView(btn.dataset.view);
});

citiesList?.addEventListener("click", (e) => {
  const focus = e.target.getAttribute("data-focus");
  const del = e.target.getAttribute("data-del-city");
  if (focus) {
    const c = catalog.cities.find((x) => x.id === focus);
    if (c) {
      map.fitBounds([
        [c.minLat, c.minLng],
        [c.maxLat, c.maxLng]
      ]);
      routeCity.value = c.id;
      regionCity.value = c.id;
      render();
    }
  }
  if (del && confirm("Supprimer cette ville, ses régions et ses lignes ?")) {
    catalog.cities = catalog.cities.filter((c) => c.id !== del);
    catalog.regions = catalog.regions.filter((r) => r.cityId !== del);
    catalog.routes = catalog.routes.filter((r) => r.cityId !== del);
    saveCatalog();
  }
});

regionsList?.addEventListener("click", (e) => {
  const focus = e.target.getAttribute("data-focus-region");
  const del = e.target.getAttribute("data-del-region");
  if (focus) {
    const r = catalog.regions.find((x) => x.id === focus);
    if (r) {
      map.fitBounds([
        [r.minLat, r.minLng],
        [r.maxLat, r.maxLng]
      ]);
      routeCity.value = r.cityId;
      routeRegion.value = r.id;
      render();
    }
  }
  if (del && confirm("Supprimer cette région ?")) {
    catalog.regions = catalog.regions.filter((r) => r.id !== del);
    catalog.routes.forEach((r) => {
      if (r.regionId === del) r.regionId = "";
    });
    saveCatalog();
  }
});

routesList?.addEventListener("click", (e) => {
  const focus = e.target.getAttribute("data-focus-route");
  const del = e.target.getAttribute("data-del-route");
  if (focus) {
    const r = catalog.routes.find((x) => x.id === focus);
    if (r?.path?.length) {
      map.fitBounds(r.path.map(([lat, lng]) => [lat, lng]));
    }
  }
  if (del && confirm("Supprimer cette ligne ?")) {
    catalog.routes = catalog.routes.filter((r) => r.id !== del);
    saveCatalog();
  }
});

routeCity?.addEventListener("change", () => {
  fillRegionSelect();
  render();
  updateRouteWizard();
});

// Sécurise les boutons critiques (évite un plantage JS global)
["btnAddCity", "btnAddRegion", "btnClearPath", "btnAddRoute", "btnExport"].forEach((id) => {
  const el = document.getElementById(id);
  if (!el) console.warn("Missing element", id);
});

document.getElementById("map")?.addEventListener(
  "click",
  () => {
    const el = document.getElementById("map");
    el?.classList.add("map-clicked");
    setTimeout(() => el?.classList.remove("map-clicked"), 180);
  },
  { passive: true }
);

document.getElementById("btnRefreshUsers")?.addEventListener("click", loadUsers);
document.getElementById("btnRefreshOtps")?.addEventListener("click", loadOtps);
document.getElementById("btnLogout")?.addEventListener("click", () => TaxiAuth.logout());
document.getElementById("userModal")?.addEventListener("click", (e) => {
  if (e.target.closest("[data-close-modal]")) closeUserModal();
});
document.addEventListener("keydown", (e) => {
  if (e.key === "Escape") closeUserModal();
});

(function syncSessionUi() {
  const s = TaxiAuth.readSession?.();
  const who = document.getElementById("adminWho");
  const chip = document.getElementById("sessionChip");
  if (s?.username) {
    if (who) who.textContent = "@" + s.username;
    if (chip) chip.textContent = "Connecté · " + s.username;
  }
})();

initCatalog().then(() => {
  showView("overview");
  loadUsers();
  loadOtps();
  setInterval(loadOtps, 8000);
});
