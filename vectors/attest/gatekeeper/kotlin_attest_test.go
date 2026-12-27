package auth

// Not part of this repository's build: the CI job "reference" copies this file into auth/ of a throwaway clone of
// devXpro/mcp-gatekeeper, whose unexported exchange code it runs on the vector AppAttestVectorTest writes
// (vectors/README.md, "App connect attestation"). FH_ATTEST_VECTOR names the vector.

import (
	"crypto/sha256"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"os"
	"testing"
	"time"

	"github.com/stretchr/testify/assert"
	"github.com/stretchr/testify/require"
)

func TestKotlinAppAttest(t *testing.T) {
	raw, err := os.ReadFile(os.Getenv("FH_ATTEST_VECTOR"))
	require.NoError(t, err, "FH_ATTEST_VECTOR must name the vector")
	var vector struct {
		PublicURL      string       `json:"public_url"`
		ClientDataHash string       `json:"client_data_hash"`
		Body           exchangeBody `json:"body"`
	}
	require.NoError(t, json.Unmarshal(raw, &vector))
	body := vector.Body

	// The body, as Auth.attestation reads it.
	format, known := attestationFormat(body.AttestationFormat)
	require.True(t, known)
	require.Equal(t, formatAndroidKey, format)
	require.Empty(t, body.KeyID)
	require.Empty(t, body.Attestation)
	require.True(t, wellFormedToken(body.Code) && wellFormedToken(body.Verifier))
	var chain []string
	require.NoError(t, json.Unmarshal(body.CertificateChain, &chain))

	// The chain: a real Pixel 9 Pro's, as the app writes it, under Google's built-in roots, at a day it was valid.
	const pkg = "com.google.android.attestation"
	digest, err := base64.StdEncoding.DecodeString("EDk47kU35Z6O55L2VFBPuDRvxrNG0LvEQV/DOfz8jsE=")
	require.NoError(t, err)
	attester := func(pkg string, digest []byte) *androidAttester {
		v, err := newAndroidAttester(&AndroidAttest{Apps: []AndroidApp{{Package: pkg,
			CertDigests: []string{hex.EncodeToString(digest)}}}})
		require.NoError(t, err)
		return v
	}
	now := time.Date(2025, 9, 30, 12, 0, 0, 0, time.UTC)
	challenge := []byte("d688d763-6118-4ca6-94b2-e6cd9ed7e4e4") // what that phone was asked to attest
	got, failed := attester(pkg, digest).verify(chain, challenge, now)
	assert.Empty(t, failed)
	assert.Equal(t, pkg, got.pkg)
	other := sha256.Sum256([]byte("another developer's certificate"))
	_, failed = attester(pkg, other[:]).verify(chain, challenge, now)
	assert.Equal(t, checkApp, failed)
	_, failed = attester("org.example.lookalike", digest).verify(chain, challenge, now)
	assert.Equal(t, checkApp, failed)

	// The challenge: this app's hash is the one the exchange computes, and a phone's chain over it passes the exchange's
	// check, while the same chain naming another package does not (a test root stands in for Google's).
	hash, err := base64.RawURLEncoding.DecodeString(vector.ClientDataHash)
	require.NoError(t, err)
	want := appConnectClientDataHash(vector.PublicURL, body.Code, body.Verifier)
	require.Equal(t, want, hash)
	ca := newAndroidCA(t, time.Now())
	v := testAndroidAttester(t, ca, testAndroidOptions())
	_, failed = v.verify(ca.chain(t, hash), want, time.Now())
	assert.Empty(t, failed)
	_, failed = v.verify(ca.chain(t, hash, func(s *androidSpec) { s.pkgs = []string{otherAndroidPackage} }), want, time.Now())
	assert.Equal(t, checkApp, failed)
}
