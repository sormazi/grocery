// The only file that knows Google. Used when PROVIDER is "google".
const types = {
  grocery: ['grocery_store', 'supermarket', 'asian_grocery_store', 'warehouse_store'],
  pharmacy: ['pharmacy', 'drugstore'],
  hardware: ['hardware_store', 'home_improvement_store'],
  electronics: ['electronics_store'],
  pet: ['pet_store'],
  liquor: ['liquor_store'],
  general: ['department_store', 'discount_store', 'warehouse_store']
};
export const kinds = Object.keys(types);
export const ready = env => Boolean(env.GOOGLE_PLACES_KEY);

async function call(path, key, fields, body) {
  const response = await fetch('https://places.googleapis.com/v1/' + path, {
    method: body ? 'POST' : 'GET', redirect: 'manual', signal: AbortSignal.timeout(6000),
    headers: { 'content-type': 'application/json', 'x-goog-api-key': key, 'x-goog-fieldmask': fields },
    ...(body && { body: JSON.stringify(body) })
  });
  if (!response.ok) throw Error('google ' + response.status);
  return response.json();
}

// Only ids and coordinates leave here, because the phone may keep only those (30 days).
export async function near({ lat, lon, kinds }, { GOOGLE_PLACES_KEY: key }) {
  const { places = [] } = await call('places:searchNearby', key, 'places.id,places.location', {
    includedTypes: [...new Set(kinds.flatMap(kind => types[kind]))], maxResultCount: 20, rankPreference: 'DISTANCE',
    locationRestriction: { circle: { center: { latitude: lat, longitude: lon }, radius: 5000 } }
  });
  return {
    stores: places.map(p => ({ id: p.id, lat: p.location.latitude, lon: p.location.longitude })),
    full: places.length === 20
  };
}

// Shown right away with its credit and never stored.
export async function describe({ id }, { GOOGLE_PLACES_KEY: key }) {
  const place = await call('places/' + encodeURIComponent(id), key, 'displayName,types,businessStatus');
  const open = !place.businessStatus || place.businessStatus === 'OPERATIONAL';
  return {
    name: place.displayName?.text ?? 'a store', credit: 'Google Maps',
    kinds: open ? kinds.filter(kind => types[kind].some(type => place.types?.includes(type))) : []
  };
}
