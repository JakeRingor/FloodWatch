// Only these exact website origins can receive browser responses or be used
// as invitation link destinations. Authentication and role checks still apply.
export const primaryOrigin = 'https://floodwatch-admin.pages.dev';
const adminOrigins = new Set([primaryOrigin, 'https://floodwatch-admin.x10.mx']);

/** @param {Request} request */
export function allowedOrigin(request) {
  const origin = request.headers.get('Origin');
  if (origin === null) return primaryOrigin;
  return adminOrigins.has(origin) ? origin : null;
}
