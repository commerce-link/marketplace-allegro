# marketplace-allegro

Allegro marketplace integration for the CommerceLink platform. Implements `MarketplaceProvider`
(`marketplace-api:0.9.1`), discovered via SPI. Scope: import of paid orders only (with
the Allegro commission of each order, see below) + order
lifecycle (accept/ship/cancel) + offer export (full create/update/end cycle against
`/sale/product-offers`) + offer listing for linking offers published by another system
(`offers()`). Invoices — separate ticket (`updateInvoice` is a no-op).

## How the "paid only" import works

Checkout forms are fetched with `status=READY_FOR_PROCESSING` (per Allegro documentation:
"payment completed") and `fulfillment.status=NEW`. Additionally, for prepaid payment types
(ONLINE, WIRE_TRANSFER, SPLIT_PAYMENT, EXTENDED_TERM) `payment.finishedAt` is required.
Cash-on-delivery orders (CASH_ON_DELIVERY) are imported — payment happens on delivery.

## Offer listing

`offers()` lists the seller's offers so the app can link them to catalog products. Only offers with
publication status `ACTIVE` or `ACTIVATING` are listed (the filter is part of the list request, so
`totalCount` counts exactly the offers checked); ended offers and never-published drafts would only
produce links that keep the store's own product out of the export. The offer key follows the
order-line rule: the trimmed `external.id` (seller signature) when non-blank, otherwise the offer id.
EANs are read from the offer details, parameter `225693`. Cost: ⌈N/50⌉ list requests (page size 50)
plus one detail request per listed offer, issued sequentially. On HTTP 429 the listing signals a rate
limit with a fixed 60 s retry delay, because rest-client exposes no response headers. Offers whose
details return 404 are skipped.

## Product catalog (read-only)

`catalog()` returns `AllegroCatalog` (`MarketplaceCatalog`): `findByEan` (`GET /sale/products`, GTIN search),
`suggestCategories` (`GET /sale/matching-categories`) and `productParameters`
(`GET /sale/categories/{id}/parameters`, only parameters that describe the product, with their
`requiredForProduct` flag). `contentRules()` holds limits measured in the sandbox (name 75 characters, offer
images, 400 px minimum longer image side, allowed description tags). Names longer than 75 characters are
truncated before the category lookup, because Allegro answers such requests with `200` and an empty list instead of an error.
`productContent()` is not implemented. The description limit is 40 000 bytes (not characters): an offer above it is
rejected with `DESCRIPTION_TOO_LONG`, while the catalog product itself accepts far more. `productParameters` of a
category Allegro does not know (404) throws `MarketplaceCategoryNotFoundException`.

## Product creation

`productCreation()` returns `AllegroProductCreation` (`MarketplaceProductCreation`):

- `uploadImage(bytes, contentType)` sends the file (`POST /sale/images` on the upload host, `ALLEGRO_UPLOAD_URL`,
  default `https://upload.allegro.pl`; sandbox `https://upload.allegro.pl.allegrosandbox.pl`) and returns Allegro's own
  image address, which is the only origin a proposal accepts. Only 413, 415 and 422 (Allegro refusing the
  file itself: too big, unsupported type, unprocessable) give an empty result; 429 throws
  `MarketplaceRateLimitedException`; every other status (400, 401, 403, 404, 405, 5xx) propagates as `HttpClientException`,
  because it is not about the image (401 is renewed inside `RestApiWithRetry` first).
- `submit` (`POST /sale/product-proposals`, `language` `pl-PL`, `description` omitted when null): 201 is `Submitted`;
  400/422 is `Rejected` with the `userMessage` of every error (the `message` when there is none); 429 throws
  `MarketplaceRateLimitedException` (fixed 60 s); anything else propagates, because the outcome is then unknown.
- `status` (`GET /sale/products/{id}`): `PROPOSED` is `PENDING`, `LISTED` is `LISTED` with the id Allegro answers with
  (a merged duplicate answers with another product's id), 404 is `NOT_FOUND` (Allegro also removes some accepted
  products without giving a reason).

Two sandbox findings drive the duplicate handling. A new product is findable by GTIN only after about 32 s; until then
the same EAN submitted again creates another product with 201. Once indexed, a repeated EAN is answered with 409
`ProductDuplicate` and `existingProductId` (also when the existing product is still `PROPOSED`), and `submit` returns
`Duplicate` with the EANs of that product. A 409 can also follow matching producer code, model and image under a
different EAN, so callers must compare the returned EANs with their own. A 409 with no `existingProductId`, or whose
product then answers 404, is `Rejected` with the conflict's `userMessage`s (or `HTTP 409`): a 409 proves nothing was
created.

Sandbox smoke test (access token only; it never touches the refresh token kept by `auth.py`):

```
ALLEGRO_ACCESS_TOKEN=<sandbox access token> mvn test -Dtest=AllegroCatalogSandboxSmokeTest -Dallegro.sandbox.smoke=true
```

## Integration configuration (in-dashboard device flow)

Every store (client) uses its **own Allegro application**:

1. Logged in as the store's Allegro seller account, register an application at
   https://apps.developer.allegro.pl (device-flow type; scopes: orders read+write,
   sale offers read+write, payments write, billing read). This is a one-time step per store.
2. In the CommerceLink dashboard (store integrations → Allegro) enter the application's
   `clientId` / `clientSecret` and save.
3. Click **Authorize** on the integration row: a new tab opens with the Allegro
   confirmation page — confirm it logged in as the seller. The app polls Allegro in
   the background, receives the refresh token and stores it itself (SSM). No token
   is ever typed or copied by a human.

From then on the application refreshes and rotates tokens automatically (access 12 h,
refresh 3 months; every refresh issues a new refresh token which is persisted). If the
connection is ever lost (consent revoked, 90-day idle expiry), the **Authorize**
button reappears on the integration row — reconnect with a single click.

The descriptor declares the device endpoint via `AuthConfig.OAuth2.deviceAuthUrl`
(`ALLEGRO_DEVICE_URL`, default `https://allegro.pl/auth/oauth/device`) — the dashboard
flow is generic and works against the sandbox with the overrides listed below.


## GPSR — responsible person and producer

The offer export uses the Allegro account dictionaries (defined in the panel:
My Allegro → Sales settings, or via the `/sale/responsible-persons` and
`/sale/responsible-producers` API):

- **Responsible person** (`productSet[0].responsiblePerson`, required by
  Allegro for producers from outside the EU): selected by the entry name
  equal to the product brand (case-insensitive); when there is no match and
  the list contains exactly one entry, that entry is used; otherwise the
  offer is sent without a responsible person.
- **Responsible producer**: the producer from the Allegro catalog product
  page is preferred; when the catalog has none, the account dictionary entry
  named after the product brand is used; with neither, the offer is skipped
  (WARN in the logs).

Convention: name the dictionary entries exactly as the brand appears in the
feed (e.g. `NZXT`); a responsible-person entry that is the only one on the
list acts as the default for all brands.

Offer parameters 224017 (manufacturer code) and 237206 (model) are added only
when they appear on the parameter list of the product's category
(`GET /sale/categories/{id}/parameters`).

## Customer returns (0.6.0)

The provider exposes `MarketplaceProvider.returns()` backed by `AllegroReturns`:

- `fetchReturns()` polls `GET /order/customer-returns?createdAt.gte=<now-60d>` (beta media type
  `application/vnd.allegro.beta.v1+json`, sent per request), skips One Fulfillment returns, maps
  `items[].offerId` to the seller SKU through the checkout form (`offer.external.id`, else `offer.id` — the same
  key used at order import) and normalises the Allegro status to `DECLARED / IN_TRANSIT / DELIVERED / REFUNDED / REJECTED`.
- `refundReturn(...)` posts `POST /payments/refunds` with `QUANTITY` line items and, when asked, the delivery cost.
  `ReturnRefund.idempotencyKey` becomes Allegro's `commandId` — the app keeps it stable across redeliveries.
- `rejectReturn(...)` posts `POST /order/customer-returns/{id}/rejection` with code `REFUND_REJECTED`; a return that is
  already rejected or already refunded is left untouched.

Required scopes on the seller's Allegro application: `allegro:api:orders:read`, `allegro:api:orders:write`,
**`allegro:api:payments:write`**, **`allegro:api:billing:read`**. A store authorised before a scope was enabled on its
application (`payments:write` for returns, `billing:read` for the commission) must re-run the device flow.

## Order commission

Each imported order carries the commission Allegro charged for it (`MarketplaceProduct.commission`, summed by the app
into the order payment's fee). The checkout form has no commission, so `AllegroOrderCommission` reads
`GET /billing/billing-entries?order.id=<checkout form id>` once, when the order is fetched:

- only commission types count (`SUC`, `FSF`, `ASC`, `BRG`, `BC1`–`BC5`, `USF`, `KAC`); delivery, listing, promotion
  fees, rebates and account corrections do not;
- the commission is net of VAT (billing books gross amounts with the VAT rate beside them; the app counts a payment's
  fee as a net cost and adds VAT itself); a charge is negative and a refund of the same type positive (still marked
  `DEBIT`), so the sign decides, never `asset`;
- an offer's commission goes to the first line of that offer, commission tied to no offer to the first line;
- the commission is not refreshed later (rebates, refunds on returns stay out);
- any billing failure (e.g. HTTP 403 for a store authorised before `allegro:api:billing:read` was enabled) gives
  commission 0 with a `WARNING` per order and never blocks the import. Such stores must re-run the device flow;
- billing is asked one order after another, so one fetch gives it 120 s in total: once they are used up (billing hangs
  or is slow), the remaining orders of that fetch get commission 0 with a `WARNING`, without asking. A call started
  just before the end can still hang for the HTTP client's 60 s (up to three calls after a 401), so the fetch usually
  ends within about three minutes, inside the orders-import message's visibility timeout (300 s);
- an order's entries are read in pages of 100, at most 10 pages; billing still full after that gives 0, as an endpoint
  ignoring the offset would repeat the same entries.

Line-item matching falls back to a private `normaliseCode` helper (uppercase, applied only when comparing
against a legacy order's uppercased key) that deliberately duplicates the app's `UnifiedProductIdentifiers.unifyMfn`
normalisation, rather than depending on `commercelink-commons` from this thin ServiceLoader adapter. If
`unifyMfn`'s semantics ever change, this copy must be updated in lockstep or return matching silently drifts.

Not covered on purpose: replacement/repair outcomes (`NEW_ITEM_SENT`, `ITEM_FIXED`) — reject those manually in the
Allegro panel; disputes (`/sale/issues`); refund status polling. Since 2026-09-01 Allegro refunds automatically on the
8th day after the return parcel is delivered unless the seller refunds or rejects — the app surfaces such refunds as
a store notification.

Sandbox: a customer return can only be created from the buyer's web UI (no API); the parcel will stay in `CREATED`.
Refunds and rejections work on the sandbox (top up the seller balance with the payment simulator first).
Smoke test: `mvn test -Dtest=AllegroReturnsSandboxSmokeTest -Dallegro.sandbox.smoke=true` with
`ALLEGRO_CLIENT_ID/SECRET/REFRESH_TOKEN` (+ `ALLEGRO_SMOKE_ORDER_ID`/`ALLEGRO_SMOKE_MFN` for a refund,
`ALLEGRO_SMOKE_RETURN_ID` for a rejection).

## Testing on the Allegro Sandbox

1. Create TWO free accounts at https://allegro.pl.allegrosandbox.pl (seller + buyer);
   fictional data is fine, the 2FA SMS code is always 123456. On the seller account fill in
   the company data and sales settings in the Sales Center.
2. Register an application at https://apps.developer.allegro.pl.allegrosandbox.pl
   (device flow, scopes orders read+write and billing read) — credentials are separate from production.
3. Seller refresh token — manual OAuth2 device flow (RFC 8628) against
   `BASE=https://allegro.pl.allegrosandbox.pl/auth/oauth` (production: `https://allegro.pl/auth/oauth`):
   `curl -u "$CLIENT_ID:$CLIENT_SECRET" -d "client_id=$CLIENT_ID" "$BASE/device"`, open the
   returned `verification_uri_complete` logged in as the seller and confirm, then poll
   `curl -u "$CLIENT_ID:$CLIENT_SECRET" -d "grant_type=urn:ietf:params:oauth:grant-type:device_code" -d "device_code=<device_code>" "$BASE/token"`
   until it returns the `refresh_token` (on `authorization_pending` wait `interval` seconds and retry).
4. List an offer as the seller (sandbox UI), buy it as the buyer and PAY for it in the
   payment simulator (payments-simulator.allegrosandbox.pl — choose a successful payment).
   The order transitions to READY_FOR_PROCESSING.
5. Smoke test:
   `ALLEGRO_CLIENT_ID=... ALLEGRO_CLIENT_SECRET=... ALLEGRO_REFRESH_TOKEN=... \
    mvn test -Dtest=AllegroSandboxSmokeTest -Dallegro.sandbox.smoke=true`

   Note: Allegro rotates refresh tokens — the smoke test's token refresh invalidates the
   token you exported. Run a fresh device-flow (step 3) to obtain a new refresh token before
   pasting it into the app form in step 6; a consumed token pasted into the form will
   immediately mark the connection as lost.
6. E2E in the application: run the app with
   `-DALLEGRO_API_URL=https://api.allegro.pl.allegrosandbox.pl`
   `-DALLEGRO_UPLOAD_URL=https://upload.allegro.pl.allegrosandbox.pl`
   `-DALLEGRO_TOKEN_URL=https://allegro.pl.allegrosandbox.pl/auth/oauth/token`
   `-DALLEGRO_DEVICE_URL=https://allegro.pl.allegrosandbox.pl/auth/oauth/device`,
   enter the sandbox application's `clientId`/`clientSecret` in the store integrations,
   save, and click **Authorize** (confirm the opened page logged in as the sandbox
   seller). The manual step-3 flow is only needed for the standalone smoke test (step 5).
   Note: the import listener (`MarketplaceOrdersImportEventListener`) runs only with
   `application.env=prod` — locally the import is verified by the smoke test.

Sandbox limitations: the payment simulator does not allow changing the amount (no over/underpayment
tests), it can be unstable (504s), and account activation can be delayed.
