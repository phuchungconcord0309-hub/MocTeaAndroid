-- MOC Tea: FCM notifications to registered manager devices only.
-- Run once in Supabase SQL Editor after deploying Edge Function "moc-push".
-- Before running, create a Vault secret named moc_push_hook_secret with the same
-- value as the Edge Function secret MOC_PUSH_HOOK_SECRET.

create extension if not exists pg_net with schema extensions;

create table if not exists public.moc_push_devices (
  token text primary key,
  created_at timestamptz not null default now(),
  last_seen_at timestamptz not null default now()
);

alter table public.moc_push_devices enable row level security;
revoke all on public.moc_push_devices from public, anon, authenticated;

-- The Edge Function uses service_role to validate the manager PIN and save tokens.
grant execute on function public.moc_view_orders_with_pin(text) to service_role;

-- Deferred trigger reads the completed row at transaction commit. This matters
-- because moc_create_order_v2 first inserts total_amount=0, then updates the total.
create or replace function public.moc_notify_new_order()
returns trigger
language plpgsql
security definer
set search_path = public, net, vault
as $$
declare
  v_hook_secret text;
  v_order public.orders%rowtype;
begin
  select * into v_order
    from public.orders
   where id = new.id;

  if not found or v_order.status <> 'pending' then
    return new;
  end if;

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
        'id', v_order.id,
        'order_code', v_order.order_code,
        'public_order_code', v_order.public_order_code,
        'total_amount', v_order.total_amount,
        'status', v_order.status
      )
    )
  );
  return new;
end;
$$;

drop trigger if exists trg_moc_notify_new_order on public.orders;
create constraint trigger trg_moc_notify_new_order
after insert on public.orders
deferrable initially deferred
for each row
execute function public.moc_notify_new_order();

-- After deploying the Edge Function and setting MOC_PUSH_HOOK_SECRET there,
-- create the matching Vault secret with:
-- select vault.create_secret('PASTE_THE_SAME_HOOK_SECRET', 'moc_push_hook_secret');


-- Restore the red pending-order counter beside "XEM ĐƠN ĐẶT HÀNG".
-- Exposes only an aggregate count, never customer or order details.
create or replace function public.moc_pending_order_count()
returns jsonb
language sql
security definer
set search_path = pg_catalog, public
as $$
  select jsonb_build_object(
    'success', true,
    'count', count(*)::integer
  )
  from public.orders
  where status = 'pending';
$$;

revoke all on function public.moc_pending_order_count() from public;
grant execute on function public.moc_pending_order_count() to anon, authenticated;
