# Going live with real WhatsApp messages

CareRelay starts in simulated mode: messages appear under *Front desk > WhatsApp* and nothing leaves the app. These are the steps to send real ones. Prices and rules were checked on 28 December 2026 and change often, so check [Meta's own pages](https://developers.facebook.com/docs/whatsapp) again before you start.

## Steps

1. Create a Meta business account and a WhatsApp Business app, and complete business verification.
2. Try it first with Meta's test number. It can only reach five phones that you verify yourself.
3. Add the real phone number. It must not be in use in the normal WhatsApp app.
4. Submit the nine message texts for approval, category *utility*, language English (`en`). The texts are in `MessageTemplate.java`. The name of each is `carerelay_` plus its name in lower case, for example `carerelay_visit_booked`. Add the quick-reply buttons in the same order as in the code.
5. Set the variables below and restart.
6. In the Meta app, set the webhook address to `https://<your-domain>/api/v1/whatsapp/webhook`, enter your verify token, and subscribe to `messages`.
7. Book a visit for your own number and answer an offer before you let clinics use it.

| Variable | Value |
|---|---|
| `WHATSAPP_MODE` | `CLOUD` |
| `WHATSAPP_PHONE_NUMBER_ID` | From the WhatsApp page of the Meta app |
| `WHATSAPP_ACCESS_TOKEN` | A system user's permanent token |
| `WHATSAPP_APP_SECRET` | From the app's basic settings; checks that a webhook call is from Meta |
| `WHATSAPP_VERIFY_TOKEN` | Any long random text you choose |

The app refuses to start in `CLOUD` mode when one of them is missing.

## Cost and rules to know

- A utility message to an Indian number costs about Rs 0.115 plus GST. One visit usually needs three: the confirmation, the reminder one hour before, and the message when it is completed.
- Since 1 October 2026, replies inside the 24-hour service window are charged too, after 1,000 free ones per number each month.
- The patient must agree first, and what they agree to must name the business. The booking panel records when, and which administrator ticked it. Without it CareRelay sends nothing and asks the clinic to call.
- India's data protection act (DPDP): the main duties start around 14 May 2027. Before real patients are added, get advice on the notice, how long records are kept, and how a patient asks for deletion. None of those three is built.
