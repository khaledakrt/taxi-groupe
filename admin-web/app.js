const STORAGE_KEY = "taxi_groupe_admin_catalog_v3";

let catalog = { cities: [], regions: [], routes: [] };
let drawing = false;
let draftPath = [];
let draftLine = null;
let draftMarkers = [];
let routeLayers = [];

const map = L.map("map").setView([36.8065, 10.1815], 12);
L.tileLayer("https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png", {
  maxZoom: 19,
  attribution: "&copy; OpenStreetMap"
}).addTo(map);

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
  const stored = loadCatalogFromStorage();
  if (stored?.cities?.length) {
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
}

function fillCitySelects() {
  const options = catalog.cities
    .map((c) => `<option value="${c.id}">${c.name}</option>`)
    .join("");
  routeCity.innerHTML = options;
  regionCity.innerHTML = options;
}

function fillRegionSelect() {
  const cityId = routeCity.value || catalog.cities[0]?.id;
  const regions = catalog.regions.filter((r) => r.cityId === cityId);
  routeRegion.innerHTML =
    regions.map((r) => `<option value="${r.id}">${r.name}</option>`).join("") ||
    `<option value="">(aucune région)</option>`;
}

function render() {
  fillCitySelects();
  fillRegionSelect();

  citiesList.innerHTML =
    catalog.cities
      .map(
        (c) => `
      <div class="card">
        <strong>${c.name} (${c.id})</strong>
        <div class="meta">${c.enabled ? "OUVERTE" : "fermée"} · ${
          catalog.regions.filter((r) => r.cityId === c.id).length
        } région(s) · ${
          catalog.routes.filter((r) => r.cityId === c.id).length
        } ligne(s)</div>
        <div class="actions">
          <button type="button" data-focus="${c.id}">Voir</button>
          <button type="button" class="danger" data-del-city="${c.id}">Supprimer</button>
        </div>
      </div>`
      )
      .join("") || `<div class="meta">Aucune ville</div>`;

  const selectedCity = routeCity.value || catalog.cities[0]?.id;
  const regions = catalog.regions.filter((r) => r.cityId === selectedCity);
  regionsList.innerHTML =
    regions
      .map(
        (r) => `
      <div class="card">
        <strong>${r.name}</strong>
        <div class="meta">${r.id} · ${
          catalog.routes.filter((x) => x.regionId === r.id).length
        } ligne(s)</div>
        <div class="actions">
          <button type="button" data-focus-region="${r.id}">Voir</button>
          <button type="button" class="danger" data-del-region="${r.id}">Supprimer</button>
        </div>
      </div>`
      )
      .join("") || `<div class="meta">Pas encore de région</div>`;

  const routes = catalog.routes.filter((r) => r.cityId === selectedCity);
  routesList.innerHTML =
    routes
      .map((r) => {
        const regionName =
          catalog.regions.find((x) => x.id === r.regionId)?.name || r.regionId || "—";
        return `
      <div class="card">
        <strong>${r.name}</strong>
        <div class="meta">${regionName} · ${r.path.length} points · ${
          r.description || ""
        }</div>
        <div class="actions">
          <button type="button" data-focus-route="${r.id}">Voir</button>
          <button type="button" class="danger" data-del-route="${r.id}">Supprimer</button>
        </div>
      </div>`;
      })
      .join("") || `<div class="meta">Pas encore de ligne</div>`;

  drawRoutesOnMap();
}

function drawRoutesOnMap() {
  routeLayers.forEach((l) => map.removeLayer(l));
  routeLayers = [];
  catalog.routes.forEach((r) => {
    if (!r.path?.length) return;
    const latlngs = r.path.map(([lat, lng]) => [lat, lng]);
    const line = L.polyline(latlngs, { color: "#0B6E4F", weight: 5 }).bindPopup(r.name);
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
      fillOpacity: 0.03
    }).bindPopup(c.name);
    rect.addTo(map);
    routeLayers.push(rect);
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
      fillOpacity: 0.08
    }).bindPopup(`Quartier : ${r.name}`);
    poly.addTo(map);
    routeLayers.push(poly);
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
  routePath.value = "";
}

document.getElementById("btnAddCity").onclick = () => {
  const id = document.getElementById("cityId").value.trim().toLowerCase().replace(/\s+/g, "_");
  const name = document.getElementById("cityName").value.trim();
  const center = parseCenter(document.getElementById("cityCenter").value.trim());
  if (!id || !name || !center) {
    alert("Id, nom et centre (lat,lng) requis");
    return;
  }
  if (catalog.cities.some((c) => c.id === id)) {
    alert("Ville déjà existante");
    return;
  }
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
  document.getElementById("cityId").value = "";
  document.getElementById("cityName").value = "";
  document.getElementById("cityCenter").value = "";
};

document.getElementById("btnAddRegion").onclick = () => {
  const cityId = regionCity.value;
  const id = document.getElementById("regionId").value.trim().toLowerCase().replace(/\s+/g, "_");
  const name = document.getElementById("regionName").value.trim();
  const center = parseCenter(document.getElementById("regionCenter").value.trim());
  const delta = Number(document.getElementById("regionDelta").value) || 0.04;
  if (!cityId || !id || !name || !center) {
    alert("Ville, id, nom et centre requis");
    return;
  }
  if (catalog.regions.some((r) => r.id === id)) {
    alert("Région déjà existante");
    return;
  }
  // Polygone quartier (octogone) — pas un simple rectangle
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
  document.getElementById("regionId").value = "";
  document.getElementById("regionName").value = "";
  document.getElementById("regionCenter").value = "";
};

document.getElementById("btnStartPath").onclick = () => {
  drawing = true;
  clearDraft();
  alert("Clique les points sur la carte. Double-clic pour terminer.");
};

document.getElementById("btnClearPath").onclick = () => {
  drawing = false;
  clearDraft();
};

document.getElementById("btnAddRoute").onclick = async () => {
  const cityId = routeCity.value;
  const regionId = routeRegion.value || "";
  const name = document.getElementById("routeName").value.trim();
  const description = document.getElementById("routeDesc").value.trim();
  const waypoints = parsePath(routePath.value);
  if (!cityId || !name || waypoints.length < 2) {
    alert("Ville + nom + au moins 2 points");
    return;
  }
  const btn = document.getElementById("btnAddRoute");
  btn.disabled = true;
  btn.textContent = "Calcul du trajet sur les rues…";
  try {
    const path = await snapToRoads(waypoints);
    catalog.routes.push({
      id: `${cityId}_${Date.now() % 100000}`,
      cityId,
      regionId,
      name,
      description: (description || name) + " (suivi rues)",
      path
    });
    drawing = false;
    clearDraft();
    document.getElementById("routeName").value = "";
    document.getElementById("routeDesc").value = "";
    saveCatalog();
  } catch (err) {
    alert("Impossible de coller aux rues: " + (err.message || err));
  } finally {
    btn.disabled = false;
    btn.textContent = "Enregistrer la ligne";
  }
};

/** Colle le tracé au réseau routier (voiture) via OSRM. */
async function snapToRoads(waypoints) {
  const coords = waypoints.map(([lat, lng]) => `${lng},${lat}`).join(";");
  const url =
    `https://router.project-osrm.org/route/v1/driving/${coords}` +
    `?overview=full&geometries=geojson`;
  const res = await fetch(url);
  if (!res.ok) throw new Error("OSRM HTTP " + res.status);
  const data = await res.json();
  if (data.code !== "Ok" || !data.routes?.[0]?.geometry?.coordinates?.length) {
    throw new Error(data.message || data.code || "itinéraire introuvable");
  }
  const all = data.routes[0].geometry.coordinates.map(([lng, lat]) => [lat, lng]);
  const step = Math.max(1, Math.floor(all.length / 120));
  const out = [];
  for (let i = 0; i < all.length; i += step) out.push(all[i]);
  const last = all[all.length - 1];
  const prev = out[out.length - 1];
  if (prev[0] !== last[0] || prev[1] !== last[1]) out.push(last);
  return out;
}

document.getElementById("btnExport").onclick = () => {
  const blob = new Blob([JSON.stringify(catalog, null, 2)], { type: "application/json" });
  const url = URL.createObjectURL(blob);
  const a = document.createElement("a");
  a.href = url;
  a.download = "taxi_groupe_catalog.json";
  a.click();
  URL.revokeObjectURL(url);
};

document.getElementById("fileImport").onchange = async (e) => {
  const file = e.target.files?.[0];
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
};

citiesList.addEventListener("click", (e) => {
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

regionsList.addEventListener("click", (e) => {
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

routesList.addEventListener("click", (e) => {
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

routeCity.addEventListener("change", () => {
  fillRegionSelect();
  render();
});

map.on("click", (e) => {
  if (!drawing) {
    const value = `${e.latlng.lat.toFixed(5)},${e.latlng.lng.toFixed(5)}`;
    document.getElementById("cityCenter").value = value;
    document.getElementById("regionCenter").value = value;
    return;
  }
  draftPath.push([e.latlng.lat, e.latlng.lng]);
  routePath.value = draftPath.map(([lat, lng]) => `${lat.toFixed(5)},${lng.toFixed(5)}`).join(" ; ");
  draftMarkers.push(L.circleMarker(e.latlng, { radius: 5, color: "#F4A261" }).addTo(map));
  if (draftLine) map.removeLayer(draftLine);
  draftLine = L.polyline(draftPath, { color: "#F4A261", weight: 4, dashArray: "6 6" }).addTo(map);
});

map.on("dblclick", (e) => {
  if (!drawing) return;
  L.DomEvent.stopPropagation(e);
  drawing = false;
});

initCatalog();
