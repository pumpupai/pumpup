import { config } from "@/infra/config";

/// Firebase web app config (`run-tofu output` → `firebase_web_config`) — public, used only for FCM web push.
type FirebaseConfig = {
  apiKey: string;
  authDomain: string;
  projectId: string;
  messagingSenderId: string;
  appId: string;
};

type CloudConfig = {
  posthogApiKey: string;
  clerkPublishableKey: string;
  knockPublicKey: string;
  knockFeedChannelId: string;
  knockSlackChannelId: string;
  slackClientId: string;
  knockFcmChannelId: string;
  firebase: FirebaseConfig;
  firebaseVapidKey: string;
};

const BASE_CLOUD_CONFIG: CloudConfig = {
  posthogApiKey: "phc_r2JC6G8buDMlPRqfuSMJ7KwuWzohyH8A2oKMcG5qT1m",
  clerkPublishableKey: "pk_test_Y3Jpc3Atc3VuYmVhbS0xMi5jbGVyay5hY2NvdW50cy5kZXYk",
  knockPublicKey: "pk_test_YjPyJJ8X-SEwmkCsi0gbp6OBsVHNEGqGIYwyJuMsYhM",
  knockFeedChannelId: "d94d716c-ca46-4672-a076-c2bfeae3e7c3",
  knockSlackChannelId: "19fe44be-e54e-43f0-860d-a0ecda92b809",
  slackClientId: "5995569180375.12271424958979",
  knockFcmChannelId: "7c847c1d-0fa0-495b-9d51-d80394b29e25",
  firebase: {
    apiKey: "AIzaSyAPSjrh4XyhfwJAtx1xtEV2ukqTbB1XJ7Y",
    authDomain: "pumpup-1-local.firebaseapp.com",
    projectId: "pumpup-1-local",
    messagingSenderId: "915208588572",
    appId: "1:915208588572:web:721785a6f326cbb2703ed9",
  },
  firebaseVapidKey: "BDP5DKafU92-GFVTKWw7fD5LcWpSeVFZuwpEt0DQZL4h_U5-x6ZC9Xl4QW-j4s_HDMu80ZmKnnvjTfLIGQuHQD0",
};

const DEPLOYED_CLOUD_CONFIG: CloudConfig = {
  ...BASE_CLOUD_CONFIG,
  clerkPublishableKey: "pk_live_Y2xlcmsucHVtcHVwLmNvbSQ",
  posthogApiKey: "phc_nyLx5gCwhxzg2BUh65AmQhUX9CLuPSEomJJ8k9UEGded",
  knockPublicKey: "pk_tGvrWo5ZM-lLVv32YrtgG3hrRO8IeuWbBbGvLdVOcMM",
  slackClientId: "5995569180375.12369957773633",
  firebase: {
    apiKey: "AIzaSyCL_gLQz8who8OqCO-2Y52oTWbR62Xf9N0",
    authDomain: "pumpup-1-prod.firebaseapp.com",
    projectId: "pumpup-1-prod",
    messagingSenderId: "1068448878370",
    appId: "1:1068448878370:web:9a8c0ea5454e3bf4281f7b",
  },
  firebaseVapidKey: "BFCAH8PeN0cCAmW7rn3vsk5p-mWDRsaiE247ChfoakAGQbEoA1OVfCx1NEiEvdLKiKJYvC6Kx0_Y-F_ZVvwSgkg",
};

function setupCloudConfig(): CloudConfig {
  switch (config.env) {
    case "cloud":
      return DEPLOYED_CLOUD_CONFIG;
    default:
      return BASE_CLOUD_CONFIG;
  }
}

export const cloudConfig = setupCloudConfig();

/// How long a server-minted Knock token query stays fresh (the BE token lives 1 day).
export const KNOCK_TOKEN_STALE_MS = 12 * 60 * 60 * 1000;
