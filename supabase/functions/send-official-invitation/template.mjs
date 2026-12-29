const escapeHtml = value => String(value).replace(/[&<>"']/g, c => ({
  '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;',
}[c]));

export function invitationMessage(link, expiresAt) {
  const expiry = new Intl.DateTimeFormat('en-PH', {
    timeZone: 'Asia/Manila', year: 'numeric', month: 'long', day: 'numeric',
    hour: 'numeric', minute: '2-digit', hour12: true,
  }).format(new Date(expiresAt)) + ' (Philippine time, UTC+8)';
  const subject = 'FloodWatch Sta. Ana — Invitation bilang Barangay Official';
  const intro = 'Inimbitahan ka ng Main Admin ng FloodWatch Sta. Ana na magsuri ng mga ulat ng baha at mamahala ng mga alerto.';
  const instructions = 'Gamitin ang email na nakatanggap nito. Kung may FloodWatch account ka na, mag-sign in. Kung bago ka, mag-sign up, kumpirmahin ang hiwalay na signup email, at bumalik sa imbitasyong ito.';
  const safety = 'Para sa iyo lang ang link na ito. Huwag itong ipasa. Kung hindi mo inaasahan ang imbitasyon, huwag buksan ang link at magtanong sa inyong Main Admin.';
  return {
    subject,
    text: `FloodWatch Sta. Ana\n\n${intro}\n\nSet up official account:\n${link}\n\nValid hanggang: ${expiry}\n\n${instructions}\n\n${safety}`,
    // No tracking pixels, remote images, URL shorteners or external assets.
    html: `<!doctype html><html lang="fil"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"></head>
<body style="margin:0;padding:24px 12px;background:#f3f6f7;color:#172f39;font-family:Arial,sans-serif">
<table role="presentation" style="width:100%;max-width:600px;margin:0 auto;background:#fff;border:1px solid #dce5e8;border-radius:12px"><tr><td style="padding:28px">
<p style="margin:0 0 20px;color:#087c87;font-size:16px;font-weight:bold">FloodWatch Sta. Ana</p>
<h1 style="font-size:24px;line-height:1.3;margin:0 0 18px">Invitation bilang Barangay Official</h1>
<p style="font-size:16px;line-height:1.6">${escapeHtml(intro)}</p>
<p style="margin:28px 0"><a href="${escapeHtml(link)}" style="display:inline-block;background:#087c87;color:#fff;padding:15px 22px;border-radius:6px;text-decoration:none;font-weight:bold">Set up official account</a></p>
<p style="font-size:14px;line-height:1.5"><strong>Valid hanggang:</strong> ${escapeHtml(expiry)}</p>
<p style="font-size:15px;line-height:1.6">${escapeHtml(instructions)}</p>
<hr style="border:0;border-top:1px solid #dce5e8;margin:24px 0">
<p style="font-size:13px;line-height:1.6;color:#475c65">${escapeHtml(safety)}</p>
</td></tr></table></body></html>`,
  };
}
