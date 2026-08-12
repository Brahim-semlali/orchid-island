const API_BASE = process.env.REACT_APP_API_URL || 'http://localhost:9091';

/**
 * Send one or more files to the preview endpoint.
 * All files land in the same server-side temp directory, which is required
 * for MapInfo TAB (needs .DAT / .MAP / .ID siblings to be present).
 */
export async function previewGisFile(files) {
  const formData = new FormData();
  // files can be a single File or an array of Files
  const list = Array.isArray(files) ? files : [files];
  list.forEach((f) => formData.append('file', f));

  const response = await fetch(`${API_BASE}/api/gis/preview`, {
    method: 'POST',
    body: formData,
  });

  if (!response.ok) {
    const body = await response.json().catch(() => ({}));
    throw new Error(body.error || 'Aperçu impossible');
  }

  return response.json();
}
