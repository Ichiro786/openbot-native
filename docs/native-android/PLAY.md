# Android store and privacy drafts

For review only. The Android build is **1.0.0**. Play publication remains separate and requires [release verification](VERIFY.md), owner approval and the decisions below.

## Store listing

**dusk native**

Chat with your Dusk bots, follow tasks and answer requests on the go.

Pair an existing Dusk workspace to continue conversations from your Android phone. Switch between workspaces, attach files, review approvals and queue messages while offline. Choose which phone features to connect. Live voice calls require a compatible Gemini key. Notifications depend on your workspace and build.

## Play review checklist

- Confirm distribution rights and retain the licence notice. Resolve commercial terms with dusk bot before a paid listing.
- Confirm developer ownership, upload certificate, Play app signing and the app-signing SHA-256 entry on dusk.bot. Verify the signed Play bundle, mapping file, package ID and version code against installed builds.
- Prepare screenshots using synthetic conversations. Cover pairing, a chat, an approval and voice controls. Provide reviewers with an approved disposable workspace through the private review process.
- Demonstrate the microphone service on a real phone. Start from a visible user action, grant permission, background the app, then mute and end from the notification. Verify capture stops. Show the in-app end action with notifications denied.
- Verify the [account page](https://dusk.bot/account) and the deletion flow from Settings → Manage avatar & account. Confirm the public deletion URL, request handling, retention periods and the distinction between forgetting a workspace and deleting an account.
- Long-pressing a reply and choosing Report opens an email draft. Check the flow without an email handler and decide whether an in-app reporting channel is needed. Obtain product and legal approval for AI disclosure and consent before release.

## Data safety working inventory

| Data | Use and recipients | Review before submission |
| --- | --- | --- |
| Account, device and workspace identifiers | Pairing, sessions, account service and workspace access | Verify retention and revocation across hosts |
| Chat, bot replies, files, photos and mailbox content | Workspace, selected AI providers and enabled tools | Confirm each operator’s use, retention and deletion process |
| Credentials and connection settings | Workspace opens sealed credentials to connect to the selected service | Verify provider storage, disconnect and access controls |
| Voice audio and transcripts | Gemini Live for calls, workspace for bot questions, configured speech services for dictation | Verify provider handling and consent separately |
| Contacts, calendars and location | Phone integrations enabled by the user, subject to Android permissions | Verify grants, precision and each read or write path |
| Push token, delivery metadata, encrypted previews and presence | Workspace, push relay and Firebase for delivery, workspace for active thread status | Check lock-screen visibility, token removal and SDK diagnostics |
| Feedback and reports | Selected email app and support if sent | Confirm support retention and access |

Confirm required versus optional collection, sharing, processing duration, transport protection and deletion for each deployment and SDK. The inventory is a draft for the owner to reconcile with the release binary and service contracts.

## Privacy notice draft

When you pair this phone, it connects to the workspace you choose. Messages and files you send go to that workspace. The bots and integrations you use may send content to their configured AI and service providers. Check with your workspace operator before sharing sensitive information.

The phone keeps pairing credentials and optional call and preview keys in an encrypted vault. The workspace can open mailbox credentials to sign you in. Calls send microphone audio to Gemini and may pass questions to your bot. Calls can continue in the background until ended. You can revoke microphone and other phone permissions in Android settings.

When push is configured, Firebase and the relay handle delivery information. The phone can display decrypted message previews in notifications. Use Android notification settings to control lock-screen visibility. The app reports foreground presence and the open conversation to your workspace.

Forgetting a workspace removes its local pairing. Ask its operator about stored messages and backups. Use [account management](https://dusk.bot/account) for account controls. A reply report opens a draft in your email app for review before sending.

Before publication, confirm the responsible operator, contact details, retention periods, deletion exceptions and coverage of the [linked privacy policy](https://dusk.bot/privacy).
