-- MOC Tea: FCM notifications to registered manager devices only.
-- Run once in Supabase SQL Editor after deploying Edge Function "moc-push".
-- Before running, create a Vault secret named moc_push_hook_secret and set
-- the same value as Edge Function secret MOC_PUSH_HOOK_SECRET.

create extension if not exists pg_net with schema extensions;

create table if not exists public.moc_push_devices (
  token text primary key,
  created_at timestamptz not null default now(),
  last_seen_at timestamptz not null default now()
);

alter table public.moc_push_devices enable row level security;
revoke all on public.moc_push_devices from public, anon, authenticated;

-- The Edge Function uses the service role to validate the manager PIN and save tokens.
grant execute on function public.moc_view_orders_with_pin(text) to service_role;

create or replace function public.moc_notify_new_order()
returns trigger
language plpgsql
security definer
set search_path = public, net, vault
as $$
declare
  v_hook_secret text;
begin
  select decrypted_secret
    into v_hook_secret
    from vault.decrypted_secrets
   where name = 'moc_push_hook_secret'
   limit 1;

  if v_hook_secret is null then
    raise warning 'MOC Tea push: Vault secret moc_push_hook_secret is missing.';
    return new;
  end if;

  perform net.http_post(
    url := 'https://dvsthqtpxurnvucmlxdg.supabase.co/functions/v1/moc-push',
    headers := jsonb_build_object(
      'Content-Type', 'application/json',
      'x-moc-hook-secret', v_hook_secret
    ),
    body := jsonb_build_object(
      'action', 'send',
      'order', jsonb_build_object(
        'id', new.id,
        'order_code', new.order_code,
        'public_order_code', new.public_order_code,
        'total_amount', new.total_amount,
        'status', new.status
      )
    )
  );
  return new;
end;
$$;

drop trigger if exists trg_moc_notify_new_order on public.orders;
create trigger trg_moc_notify_new_order
after insert on public.orders
for each row
when (new.status = 'pending')
execute function public.moc_notify_new_order();

-- After adding the secret in Vault, run:
-- select vault.create_secret('PASTE_A_LONG_RANDOM_SECRET_HERE', 'moc_push_hook_secret');
