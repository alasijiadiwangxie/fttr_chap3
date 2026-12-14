// Independent data-field check, not a full 802.11bn waveform. Build with g++ -std=c++17 -O3.
// Usage: link_reference matrices.txt slots.txt [profiles.txt] < cases.txt > results.txt
// profiles: id [234 absolute per-stream SNRs in dB, ascending data-tone order].
// If supplied, a profile replaces the scalar SNR and interference mask of each case.
// slots: mode slot [234 segment numbers in ascending data-tone order]. Mode RRU or DRU, slot 0..3.
// cases: id mcs perStreamSnrDb|clean dropDb mask slot mode payloadBytes trials seed
// results: id trials errorPackets informationBitsPerWord wordsPerPacket
// A packet comprises ceil(payloadBits/K) *complete* words. No MAC headers, shortening or puncturing.
// The mask uses bits 0..3 from low to high frequency. Two ideal separable streams, perfect CSI.
// HE stream parser and tone mapper are used for both RU layouts as an explicit modeling assumption.
// Alternative: link_reference matrices.txt --channel15. Each case is:
// id ru trials seed [per-stream dB per data tone in frequency order].
// Outputs id trials errors(3 words) errors(6) errors(7) errors(9).
#include <algorithm>
#include <array>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <fstream>
#include <iostream>
#include <random>
#include <sstream>
#include <stdexcept>
#include <string>
#include <unordered_map>
#include <vector>

namespace {
constexpr int Z = 81, N = 24 * Z, NSD = 234;
using Bit = std::uint8_t;
using Row = std::array<int, 24>;
using Tones = std::array<int, NSD>;
using Profile = std::array<double, NSD>;
constexpr int bps[] = {1, 2, 2, 4, 4, 6, 6, 6, 8, 8, 10, 10};
constexpr int rate[] = {0, 0, 2, 0, 2, 1, 2, 3, 2, 3, 2, 3};

struct Code {
    // Sparse check rows. The first nData[r] edges touch systematic bits.
    int K;
    std::vector<int> edge, begin{0}, nData;
    explicit Code(std::istream& input, int height) : K(N - height * Z) {
        for (int row = 0; row < height; ++row) {
            Row shifts;
            for (int& s : shifts)
                if (!(input >> s) || s < -1 || s >= Z) throw std::runtime_error("bad matrix");
            for (int b = 0; b < Z; ++b) {
                for (int col = 0; col < 24; ++col) {
                    if (col == K/Z) nData.push_back(int(edge.size()));
                    int s = shifts[col];
                    if (s >= 0) edge.push_back(col * Z + (b + s) % Z);
                }
                if (int(edge.size()) - begin.back() < 2) throw std::runtime_error("invalid check degree");
                begin.push_back(int(edge.size()));
            }
        }
    }

    // All four F-3 matrices have a dual diagonal parity section. XOR all block rows
    // for the first parity block, then solve one new block per row.
    void encode(Bit* word, std::mt19937& rng) const {
        for (int k = 0; k < K;) {
            auto bits = rng();
            for (int i = 0; i < 32 && k < K; ++i, ++k) word[k] = (bits >> i) & 1;
        }
        Bit* p = word + K;
        std::fill_n(p, Z, 0);
        std::array<Bit, 12 * Z> rhs;
        int checks = N - K;
        for (int r = 0; r < checks; ++r) {
            Bit sum = 0;
            for (int j = begin[r]; j < nData[r]; ++j) sum ^= word[edge[j]];
            rhs[r] = sum;
            p[r % Z] ^= sum;
        }
        for (int b = 0; b < Z; ++b) p[Z+b] = rhs[b] ^ p[(b+1)%Z];
        for (int r = Z; r < checks-Z; ++r)
            p[r+Z] = rhs[r] ^ p[r] ^ (r >= checks/2 && r < checks/2+Z ? p[r%Z] : 0);
        if (!valid([&](int k) { return word[k]; })) throw std::runtime_error("nonzero syndrome");
    }

    template<class Decision> bool valid(Decision bit) const {
        for (int r = 0; r < N-K; ++r) {
            bool parity = false;
            for (int j = begin[r]; j < begin[r+1]; ++j) parity ^= bit(edge[j]);
            if (parity) return false;
        }
        return true;
    }

    // Layered normalized min-sum. LLR > 0 means bit 0. Stop on parity; test *all*
    // systematic information bits against the source even when the syndrome vanishes.
    bool decode(float* llr, const Bit* word, std::vector<float>& msg) const {
        auto bit = [&](int k) { return llr[k] < 0; };
        std::fill(msg.begin(), msg.end(), 0.f);
        for (int it = 0; it < 20 && !valid(bit); ++it) {
            for (int r = 0; r < N-K; ++r) {
                float first = 1e8f, second = first;
                bool neg = false;
                for (int j = begin[r]; j < begin[r+1]; ++j) {
                    float q = llr[edge[j]] - msg[j];
                    msg[j] = q;
                    neg ^= q < 0;
                    float a = std::abs(q);
                    second = std::min(second, std::max(first, a));
                    first = std::min(first, a);
                }
                for (int j = begin[r]; j < begin[r+1]; ++j) {
                    float q = msg[j];
                    float mag = 0.8f * (std::abs(q) == first ? second : first);
                    msg[j] = (neg ^ (q < 0)) ? -mag : mag;
                    llr[edge[j]] = q + msg[j];
                }
            }
        }
        for (int i = 0; i < K; ++i) if (bit(i) != word[i]) return false;
        return true;
    }
};

struct Pam {
    // Unit-energy Gray square QAM is separable into two real PAM axes (one for BPSK).
    int bits, size;
    float norm;
    int labelToLevel[32]{};
    int nearest[64][5][2]{};

    explicit Pam(int q) : bits(std::max(1, q/2)), size(1 << bits),
            norm(q == 1 ? 1.f : std::sqrt(2.f*(size*size-1)/3.f)) {
        for (int i = 0; i < size; ++i) labelToLevel[i ^ (i >> 1)] = 2*i - size + 1;
        // Every pairwise decision boundary on the unnormalized axis is an integer.
        for (int t = 0; t < 2*size; ++t) {
            float y = t - size + 0.5f;
            for (int b = 0; b < bits; ++b) {
                float best[2] = {1e8f, 1e8f};
                for (int i = 0; i < size; ++i) {
                    int v = (i >> (bits-b-1)) & 1;
                    float dist = std::abs(y-labelToLevel[i]);
                    if (dist < best[v]) {
                        best[v] = dist;
                        nearest[t][b][v] = labelToLevel[i];
                    }
                }
            }
        }
    }

    void soft(const Bit* in, float* out, float noise, float snr) const {
        int label = 0;
        for (int i = 0; i < bits; ++i) label = 2*label + in[i];
        float y = labelToLevel[label] + noise;
        int t = int(std::clamp(y+size, 0.f, float(2*size-1)));
        for (int i = 0; i < bits; ++i) {
            float d0 = y - nearest[t][i][0], d1 = y - nearest[t][i][1];
            // Max-log LLR with the actual variance of this tone, complex noise power 1/SNR.
            out[i] = std::clamp((d1*d1 - d0*d0)*snr/(norm*norm), -50.f, 50.f);
        }
    }
};

struct Case {
    std::string id, snr, mode;
    int mcs, mask, slot, bytes, trials;
    double drop;
    std::uint64_t seed;
};

std::unordered_map<std::string, Profile> readProfiles(const char* path) {
    std::ifstream input(path);
    if (!input) throw std::runtime_error("cannot open SNR profiles");
    std::unordered_map<std::string, Profile> profiles;
    std::string line, id, extra;
    while (std::getline(input, line)) {
        std::istringstream row(line);
        if (!(row >> id)) continue;
        Profile profile;
        for (double& value : profile)
            if (!(row >> value) || !std::isfinite(value) || value < -150 || value > 100)
                throw std::runtime_error("invalid or missing SNR in profile " + id);
        if (row >> extra) throw std::runtime_error("extra SNR in profile " + id);
        if (!profiles.emplace(id, profile).second) throw std::runtime_error("duplicate profile " + id);
    }
    return profiles;
}

int simulate(const Case& c, const Code& code, const Tones& segments, int words, const Profile* profile) {
    const int q = bps[c.mcs];
    const Pam pam(q);
    const bool clean = !profile && c.snr == "clean";
    const double db = clean || profile ? 60 : std::stod(c.snr);
    if (!std::isfinite(db) || !std::isfinite(c.drop) || c.drop < 0
            || db - c.drop < -150 || db > 100) throw std::runtime_error("invalid SNR or loss");
    float snr[NSD], sigma[NSD];
    for (int k = 0; k < NSD; ++k) {
        int t = 9*(k%26) + k/26; // IEEE 802.11-2024 (27-95), non-DCM HE RU242
        bool hit = (c.mask >> segments[t]) & 1;
        double toneDb = profile ? (*profile)[t] : db - (hit && !clean ? c.drop : 0.);
        snr[k] = float(std::pow(10., toneDb/10.));
        sigma[k] = clean ? 0.f : pam.norm/std::sqrt(2.f*snr[k]);
    }
    std::vector<float> msg(code.edge.size()), llr(words*N + pam.bits);
    std::vector<Bit> input(words*N + pam.bits);
    int errors = 0;
    for (int trial = 0; trial < c.trials; ++trial) {
        // Each trial starts independently, so early failure cannot desynchronize paired runs.
        std::seed_seq seed{unsigned(c.seed), unsigned(c.seed >> 32), unsigned(trial)};
        std::mt19937 rng(seed);
        std::normal_distribution<float> gaussian;
        for (int i = 0; i < words; ++i) code.encode(input.data()+i*N, rng);
        for (int k = words*N; k < words*N + pam.bits; ++k) input[k] = rng() & 1;
        int offset = 0;
        for (int i = 0; i < words; ++i) {
            // Consecutive axis groups alternate between two equal-gain streams.
            // A 1024-QAM axis can cross a codeword boundary, so retain its extra LLRs.
            for (; offset < (i+1)*N; offset += pam.bits) {
                int k = (offset / (2*q)) % NSD;
                pam.soft(input.data()+offset, llr.data()+offset, gaussian(rng)*sigma[k], snr[k]);
            }
            if (!code.decode(llr.data()+i*N, input.data()+i*N, msg)) {
                ++errors;
                break;
            }
        }
    }
    if (clean && errors) throw std::runtime_error("clean channel self-test failed");
    return errors;
}

int slotId(const std::string& mode, int slot) {
    if ((mode != "RRU" && mode != "DRU") || slot < 0 || slot >= 4)
        throw std::runtime_error("expected RRU or DRU, slot 0..3");
    return (mode == "DRU" ? 4 : 0) + slot;
}

// The 81 checks in one QC layer have disjoint inputs. Process them together
// using contiguous arrays to vectorize the identical scalar decoder above.
struct Channel15Decoder {
    static constexpr int K = 1458, layers = 6, edges = 85, stride = 88;
    const Code& code;
    int index[edges], begin[layers+1];
    alignas(32) float msg[edges][stride], cyclic[24][2*Z+8];

    explicit Channel15Decoder(const Code& c) : code(c) {
        if (code.K != K || code.edge.size() != edges * Z)
            throw std::runtime_error("expected rate-3/4 matrix");
        int n = 0;
        for (int layer = 0; layer < layers; ++layer) {
            begin[layer] = n;
            int r = layer * Z;
            for (int j = code.begin[r]; j < code.begin[r+1]; ++j) index[n++] = code.edge[j];
        }
        begin[layers] = n;
    }

    bool decode(const float* llr, const Bit* word) {
        for (int c = 0; c < 24; ++c) {
            auto* a = cyclic[c];
            std::copy_n(llr + c*Z, Z, a);
            std::copy_n(a, Z, a + Z);
            std::fill_n(a + 2*Z, 8, 0.f);
        }
        auto bit = [&](int k) { return cyclic[k/Z][k%Z] < 0; };
        std::memset(msg, 0, sizeof(msg));
        for (int it = 0; it < 20 && !code.valid(bit); ++it) {
            for (int l = 0; l < layers; ++l) {
                alignas(32) float first[stride], second[stride];
                alignas(32) int neg[stride]{};
                std::fill_n(first, stride, 1e8f);
                std::fill_n(second, stride, 1e8f);
                for (int j = begin[l]; j < begin[l+1]; ++j) {
                    auto* a = cyclic[index[j]/Z] + index[j]%Z;
                    for (int i = 0; i < stride; ++i) {
                        float q = a[i] - msg[j][i];
                        msg[j][i] = q;
                        neg[i] ^= int(q < 0);
                        float v = std::abs(q);
                        second[i] = std::min(second[i], std::max(first[i], v));
                        first[i] = std::min(first[i], v);
                    }
                }
                for (int j = begin[l]; j < begin[l+1]; ++j) {
                    int s = index[j]%Z;
                    auto* x = cyclic[index[j]/Z];
                    auto* a = x + s;
                    for (int i = 0; i < stride; ++i) {
                        float q = msg[j][i];
                        float mag = 0.8f * (std::abs(q) == first[i] ? second[i] : first[i]);
                        msg[j][i] = (neg[i] ^ int(q < 0)) ? -mag : mag;
                        a[i] = q + msg[j][i];
                    }
                    // Only lanes 0..80 are real checks. Refresh the other copy.
                    std::copy_n(x+Z, s, x);
                    std::copy_n(a, Z-s, a+Z);
                }
            }
        }
        for (int i = 0; i < K; ++i) if (bit(i) != word[i]) return false;
        return true;
    }
};

void channel15(const Code& code, bool verify) {
    const Pam pam(8);
    Channel15Decoder decoder(code);
    std::string id;
    while (std::cin >> id) {
        int ru, trials;
        std::uint64_t seed;
        if (!(std::cin >> ru >> trials >> seed) || trials <= 0)
            throw std::runtime_error("bad profile header");
        int tones, distance;
        switch (ru) {
            case 52:  tones = 48; distance = 3; break;
            case 106: tones = 102; distance = 6; break;
            case 242: tones = 234; distance = 9; break;
            case 484: tones = 468; distance = 12; break;
            default: throw std::runtime_error("unexpected RU");
        }
        std::vector<float> snr(tones), sigma(tones);
        int width = tones / distance;
        for (int t = 0; t < tones; ++t) {
            double db;
            if (!(std::cin >> db) || !std::isfinite(db) || db < -150 || db > 100)
                throw std::runtime_error("bad data-tone SNR");
            // Inverse of t = distance*(k%width) + k/width.
            int k = width*(t%distance) + t/distance;
            snr[k] = float(std::pow(10., db/10.));
            sigma[k] = pam.norm/std::sqrt(2.f*snr[k]);
        }
        int lengths[] = {3,6,7,9}, failures[4]{};
        std::vector<float> msg(code.edge.size());
        for (int trial = 0; trial < trials; ++trial) {
            std::seed_seq dataSeed{unsigned(seed), unsigned(seed >> 32), unsigned(trial), 0u};
            std::seed_seq noiseSeed{unsigned(seed), unsigned(seed >> 32), unsigned(trial), 1u};
            std::mt19937 data(dataSeed), noise(noiseSeed);
            std::normal_distribution<float> gaussian;
            // Prefix coupling across lengths: each prefix has its own full
            // codewords. No partly filled final word is shortened.
            for (int i = 0; i < 9; ++i) {
                Bit word[N];
                float llr[N];
                code.encode(word, data);
                for (int j = 0; j < N; j += 4) {
                    int k = ((i*N+j) / 16) % tones;
                    pam.soft(word+j, llr+j, gaussian(noise)*sigma[k], snr[k]);
                }
                bool ok = decoder.decode(llr, word);
                if (verify && ok != code.decode(llr, word, msg))
                    throw std::runtime_error("scalar and vector decisions disagree");
                if (!ok) {
                    for (int l = 0; l < 4; ++l) if (lengths[l] > i) ++failures[l];
                    break;
                }
            }
        }
        std::cout << id << ' ' << trials;
        for (int count : failures) std::cout << ' ' << count;
        std::cout << std::endl;
    }
}
} // namespace

int main(int argc, char** argv) try {
    if (argc != 3 && argc != 4) throw std::runtime_error("usage: link_reference matrices.txt slots.txt [profiles.txt]");
    std::ifstream matrices(argv[1]), plans(argv[2]);
    std::vector<Code> codes;
    for (int m : {12, 8, 6, 4}) codes.emplace_back(matrices, m);
    if (std::string(argv[2]) == "--channel15") {
        if (argc == 4 && std::string(argv[3]) != "--verify")
            throw std::runtime_error("expected --verify");
        channel15(codes[2], argc == 4);
        return 0;
    }
    std::array<Tones, 8> slots;
    std::array<bool, 8> seen{};
    for (int i = 0; i < 8; ++i) {
        std::string mode;
        int slot;
        if (!(plans >> mode >> slot)) throw std::runtime_error("missing tone plan");
        int idx = slotId(mode, slot);
        if (seen[idx]) throw std::runtime_error("repeated tone plan");
        seen[idx] = true;
        for (int& v : slots[idx])
            if (!(plans >> v) || v < 0 || v > 3) throw std::runtime_error("bad segment");
    }
    std::unordered_map<std::string, Profile> profiles;
    if (argc == 4) profiles = readProfiles(argv[3]);
    Case c;
    while (std::cin >> c.id) {
        if (!(std::cin >> c.mcs >> c.snr >> c.drop >> c.mask >> c.slot
                       >> c.mode >> c.bytes >> c.trials >> c.seed)
                || c.mcs < 0 || c.mcs > 11 || c.mask < 0 || c.mask > 15
                || c.bytes < 1 || c.bytes > 1'000'000 || c.trials < 1)
            throw std::runtime_error("invalid case " + c.id);
        const Code& code = codes[rate[c.mcs]];
        int words = (8*c.bytes + code.K - 1) / code.K;
        const Profile* profile = nullptr;
        if (argc == 4) {
            auto found = profiles.find(c.id);
            if (found == profiles.end()) throw std::runtime_error("missing profile " + c.id);
            profile = &found->second;
        }
        int errors = simulate(c, code, slots[slotId(c.mode,c.slot)], words, profile);
        std::cout << c.id << ' ' << c.trials << ' ' << errors << ' ' << code.K
                  << ' ' << words << std::endl;
    }
    return 0;
} catch (const std::exception& e) {
    std::cerr << e.what() << '\n';
    return 1;
}
