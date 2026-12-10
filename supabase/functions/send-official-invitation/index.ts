import { createClient } from 'https://esm.sh/@supabase/supabase-js@2.49.8';
import nodemailer from 'npm:nodemailer@7.0.11';
import { makeHandler } from './handler.mjs';

// Separate from Auth SMTP settings; never read credentials from a request.
const env = (key: string) => Deno.env.get(key) || '';
Deno.serve(makeHandler({
  configured: () => Boolean(env('INVITE_SMTP_HOST') && env('INVITE_SMTP_USER') && env('INVITE_SMTP_PASSWORD')),
  createCaller: (authorization: string) => createClient(env('SUPABASE_URL'), env('SUPABASE_ANON_KEY'), {
    global: { headers: { Authorization: authorization } },
    auth: { persistSession: false, autoRefreshToken: false },
  }),
  sendMail: async (mail: { to: string; subject: string; text: string; html: string }) => {
    const smtp = nodemailer.createTransport({
      host: env('INVITE_SMTP_HOST'), port: 465, secure: true,
      auth: { user: env('INVITE_SMTP_USER'), pass: env('INVITE_SMTP_PASSWORD') },
      connectionTimeout: 10000, greetingTimeout: 10000, socketTimeout: 20000,
      logger: false, debug: false,
    });
    try {
      const result = await smtp.sendMail({
        ...mail, from: { name: 'FloodWatch', address: env('INVITE_SMTP_USER') },
        disableFileAccess: true, disableUrlAccess: true,
      });
      if (!result.accepted?.length) throw new Error('Recipient not accepted');
    } finally { smtp.close(); }
  },
}));
