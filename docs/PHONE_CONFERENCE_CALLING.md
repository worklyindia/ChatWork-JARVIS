# ChatWork SIM conference calling

## User flow

1. During an active carrier/SIM call, tap **Add call**.
2. Select a saved contact or enter the second participant's number, then tap **Call**.
3. Android Telecom holds the first call while the second call is placed.
4. When the second participant answers, open call options and use **Merge calls** when Telecom exposes the first call as conferenceable.
5. Use **Swap calls** to switch between the active and held calls without ending either call.

## Platform and carrier constraints

- ChatWork uses Android Telecom's existing SIM-call service; it does not create a parallel VoIP conference.
- The device/SIM carrier must allow call waiting, hold, add-call and conference merge for the selected subscription.
- The merge control is shown only after Android Telecom reports a conferenceable call. ChatWork cannot force a carrier-side conference.
- Dual-SIM account selection and carrier provisioning remain controlled by Android Telecom and the carrier.
- A successful local merge request is not proof that the carrier completed the conference. Verify the call state and audio with all participants.

## Safety and recovery

- Never disconnect the first call just to place the second call.
- If the network cannot hold the first call, do not start the second call.
- If switching fails, attempt to restore the previously active call.
- Keep the existing call notification and Telecom-owned call lifecycle intact.
- Test on each target device/SIM combination; emulator-only tests cannot verify carrier conference support.
