# SnowClear

SnowClear is a Spring Boot prototype for requesting snow clearing on a user-drawn map area. Customers can attach reference photos; clearers can review open requests and their pictures, then claim a request. Order details and map geometry are kept in a local H2 database, while photo bytes are stored in a private S3-compatible Garage bucket.

## Requirements

- JDK 27 (the project compiles for Java 27)
- Garage with its S3 API enabled and reachable from the Spring Boot process
- A pre-created Garage bucket and an access key with object read/write permissions for that bucket
- Internet access in the browser for the OpenStreetMap tile layer and Leaflet map libraries loaded from their public CDNs

The default Garage S3 endpoint is `http://localhost:3900`; set it to the S3 API endpoint for your Garage deployment if it differs. Create the bucket and restricted access key using the Garage administration tools for your deployment before starting the application. The application does not create buckets or return Garage credentials to browsers.

## Configure and run

From the project root, copy `.env.example` to `.env` if you do not already have one, and fill in the Garage credentials. Keep your existing `.env` if you already have one. Spring Boot and Docker Compose read this local file; use unquoted `NAME=value` entries. Regular environment variables take precedence. Alternatively, set the Garage settings in PowerShell:

```powershell
$env:GARAGE_S3_ENDPOINT = "http://localhost:3900"
$env:GARAGE_S3_REGION = "garage"
$env:GARAGE_S3_BUCKET = "snow-clearing"
$env:GARAGE_S3_ACCESS_KEY = "your-access-key"
$env:GARAGE_S3_SECRET_KEY = "your-secret-key"
.\mvnw.cmd spring-boot:run
```

Open `http://localhost:8080` and sign in using the compact sign-in form and one of the seeded prototype accounts:

| Role | Username | Password |
| --- | --- | --- |
| Regular user | `snowuser` | `snowuser-demo` |
| Snow clearer | `snowclearer` | `snowclearer-demo` |
| Administrator | `snowadmin` | `snowadmin-demo` |

All roles use the same sign-in form; account creation is not available. Regular users can enter contact and property information, draw a closed polygon with the map's polygon tool, optionally attach up to five photos, and post a request; their job list contains only requests created by their account, including requests already claimed. Snow clearers can browse open requests, but must first submit their experience for admin review and be approved before they can claim a job. Administrators can review applications and approve clearers; approval is recorded with the reviewer and timestamp. Use **Sign out** to end the session.

The clearer verification workflow uses these session-authenticated, CSRF-protected endpoints:

| Method and path | Access | Purpose |
| --- | --- | --- |
| `GET /api/clearer/verification` | `CLEARER` | Return the clearer's application and current verification state |
| `POST /api/clearer/verification` | `CLEARER` | Submit applicant name, contact, and experience as JSON |
| `GET /api/admin/verification-applications` | `ADMIN` | List applications for review |
| `POST /api/admin/verification-applications/{username}/approve` | `ADMIN` | Approve a pending application |

An application can be submitted only once per clearer account. Review is one-way in this prototype: admins can approve pending applications but cannot reject or revoke an approval through the UI.

Accounts are stored in the `app_user` table in the local H2 database, and applications and review status are stored separately. The application stores BCrypt password hashes and seeds each demo account only when its username is missing; restarting the app does not replace existing passwords or roles. These fixed demo credentials are for local testing only and must be replaced with a secure account-management and secrets strategy before deployment.

The local H2 database is stored under `./data/snow-clearing`. Back up this directory along with the Garage bucket if you need to preserve local prototype data. The S3 bucket must be reachable and its configured access key must be permitted to put, get, and delete objects. Photo uploads are limited to JPEG, PNG, and GIF; each file can be at most 10 MB, with up to five files per request.

## Experimental snow detection

Snow detection is disabled by default. When enabled, each validated image is sent to Gemini before any storage or database writes. Snow-absent and uncertain results reject the request; provider failures also reject it rather than bypassing analysis. Orders without photos do not invoke Gemini.

Image analysis is optional, and no Gemini key is needed while it is disabled. To enable it, obtain your own key from [Google AI Studio](https://aistudio.google.com/apikey), then add or update these entries in the root `.env` (do not overwrite existing Garage settings):

```properties
GEMINI_API_KEY=your-api-key
SNOWCLEAR_IMAGEANALYSIS_ENABLED=true
SNOWCLEAR_IMAGEANALYSIS_MODEL=gemini-3.5-flash-lite
```

Run `.\mvnw.cmd spring-boot:run` from the project root. The model defaults to `gemini-3.5-flash-lite`; override it in `.env` or with `SNOWCLEAR_IMAGEANALYSIS_MODEL` in the environment. To disable analysis, set `SNOWCLEAR_IMAGEANALYSIS_ENABLED=false` and restart. Environment variables override `.env`, including an existing PowerShell setting. Each developer running a separate backend needs access to a valid key when enabling analysis; application end users do not need keys. Keep the key server-side; never commit it, put it in browser code, or paste it into logs or screenshots. `.env` is Git-ignored. Connection and response timeouts default to 10 and 60 seconds and can be adjusted with `gemini.connect-timeout` and `gemini.request-timeout`.

### Privacy, cost, and limitations

Enabling this feature sends photo content to Google for analysis; Garage being private does not prevent that external transfer. No order fields are intentionally sent, but images themselves may contain personal information. Use only test images you own or have permission to share, without people, addresses, license plates, or other sensitive information. Obtain appropriate consent and review applicable privacy obligations before processing customer images. Under Google's [terms](https://ai.google.dev/gemini-api/terms), unpaid service content and responses may be used to improve products, including human review; paid-service data is not used to improve products but may be logged for limited safety and legal purposes. The terms provide a data-use exception for users in the EEA, Switzerland, and UK, and require paid services when making API clients available to users there; check the current terms and your project's billing status rather than assuming free usage is private.

The [pricing page](https://ai.google.dev/gemini-api/docs/pricing) and [rate limits](https://ai.google.dev/gemini-api/docs/rate-limits) vary by model and tier: free quota is not available for every model, while paid usage can incur charges for image/input and output tokens. Limits, availability, and prices can change; check them before enabling billing and monitor usage. Network errors, quota exhaustion, invalid keys, unsupported images, and model changes can prevent analysis. Detection can be wrong or uncertain (for example with ice, shadows, or poor lighting); treat it as advisory, not proof of snow or a substitute for human judgment.

GIF analysis uses its first frame converted temporarily to PNG; the original GIF is stored unchanged. A converted GIF may exceed Gemini's 20 MB inline-request limit even when the original meets SnowClear's upload limit, in which case analysis fails and the order is not created. Model classifications are experimental and image instructions may still influence results despite the prompt. Requests are made sequentially, up to once per image, without automatic retries; large images and multiple concurrent uploads can consume substantial memory.

### Manual testing

1. Start with the feature disabled and no Gemini key. Submit a request with an allowed photo and confirm the normal upload and review flow works without an API call.
2. Set the key, enable the feature, select a supported model as above, and restart. Submit separate permitted photos with obvious snow and without snow; the first should be accepted and the second rejected. Results may vary and are not guaranteed classifications.
3. Try an unclear image and an invalid key or exhausted quota. Confirm errors or uncertainty are visible and do not silently become a confident detection; verify the ordinary request flow behaves as designed. Disable the feature again and confirm no further Gemini calls are made. Use provider usage metrics or safe server-side diagnostics without logging keys or image contents.

Google's [image understanding guide](https://ai.google.dev/gemini-api/docs/image-understanding) describes supported image inputs, and its [API key guide](https://ai.google.dev/gemini-api/docs/api-key) covers key management.

## Tests

Run the integration tests with:

```powershell
.\mvnw.cmd test
```

The tests use an isolated in-memory H2 database and in-memory photo storage, so they do not require a running Garage instance.

## Prototype limitations

The app has session-based sign-in and request ownership checks, but there is no account creation or payment. The requester/clearer names and contact details on an order are still supplied separately and are not verified against the signed-in profile. Requests created before ownership tracking was introduced have no associated account and are not visible to regular users; clearers can still see those legacy requests while they remain open. Verification is a prototype admin approval flow and does not independently validate submitted experience or identity documents. The fixed demo credentials are insecure and are not suitable for production. Do not expose this prototype to the public internet or use it for sensitive personal information without replacing the seeded credentials and adding production-grade account management, privacy controls, and operational hardening. The map defaults to Stockholm and uses browser-loaded OpenStreetMap/MapLibre assets; the address is entered as text and is not geocoded.
