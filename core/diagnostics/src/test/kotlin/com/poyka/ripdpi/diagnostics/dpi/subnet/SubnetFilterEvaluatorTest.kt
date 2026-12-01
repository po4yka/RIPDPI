package com.poyka.ripdpi.diagnostics.dpi.subnet

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class SubnetFilterEvaluatorTest {
    @Test
    fun numericRangesRejectAmbiguousSyntaxAndKeepBoundaryAddresses() {
        listOf("01.2.3.4", "1.2.3.+4", "1.2.3.4/024", "1.2.3.4/+24", "1.2.3.4/33").forEach {
            assertEquals(it, ArgType.Term, inferArgType(it))
        }
        assertEquals(true, IpRange("192.0.2.129/24").contains("192.0.2.0"))
        assertEquals(true, IpRange("192.0.2.129/24").contains("192.0.2.255"))
        assertEquals(false, IpRange("192.0.2.129/24").contains("192.0.3.0"))
        assertEquals(false, IpRange("192.0.2.129/24").contains("192.0.2.01"))
        assertEquals(false, IpRange("0.0.0.0/0").contains("::ffff:192.0.2.1"))
        assertEquals(true, IpRange("0.0.0.0/0").contains("255.255.255.255"))
        assertEquals(true, IpRange("192.0.2.1/32").contains("192.0.2.1"))
        assertEquals(false, IpRange("192.0.2.1/32").contains("192.0.2.2"))
    }

    @Test
    fun country_returns_all_subnets_in_country() =
        runTest {
            val evaluator = evaluator()

            assertEquals(
                setOf(range("1.1.1.0/24"), range("1.1.2.0/24"), range("1.1.3.0/24")),
                evaluator.evaluate(SubnetFilterAst.Country(listOf("de"))),
            )
        }

    @Test
    fun org_substring_match() =
        runTest {
            val evaluator = evaluator()

            assertEquals(
                setOf(
                    range("1.1.1.0/24"),
                    range("1.1.2.0/24"),
                    range("5.5.5.0/24"),
                    range("7.7.7.0/24"),
                    range("8.8.8.0/24"),
                    range("9.9.9.0/24"),
                    range("10.10.10.0/24"),
                    range("11.11.11.0/24"),
                ),
                evaluator.evaluate(SubnetFilterAst.Org(listOf("hetzner"))),
            )
        }

    @Test
    fun as_two_phase_via_ip() =
        runTest {
            val evaluator = evaluator()

            assertEquals(
                setOf(
                    range("5.5.5.0/24"),
                    range("7.7.7.0/24"),
                    range("8.8.8.0/24"),
                    range("9.9.9.0/24"),
                    range("10.10.10.0/24"),
                ),
                evaluator.evaluate(SubnetFilterAst.As(listOf("1.2.3.4"))),
            )
        }

    @Test
    fun subnet_minimal_from_ip() =
        runTest {
            val evaluator = evaluator()

            assertEquals(
                setOf(range("1.2.3.0/24")),
                evaluator.evaluate(SubnetFilterAst.Subnet(listOf("1.2.3.4"))),
            )
        }

    @Test
    fun host_resolves_via_dns() =
        runTest {
            val evaluator =
                evaluator(
                    dns =
                        object : SubnetFilterDnsResolver {
                            override suspend fun resolve(hostname: String): Set<String> =
                                when (hostname) {
                                    "blocked.example" -> setOf("1.2.3.4", "5.6.7.8")
                                    else -> emptySet()
                                }
                        },
                )

            assertEquals(
                setOf(range("1.2.3.0/24"), range("5.6.7.0/24")),
                evaluator.evaluate(SubnetFilterAst.Host(listOf("blocked.example"))),
            )
        }

    @Test
    fun and_intersection() =
        runTest {
            val evaluator = evaluator()

            assertEquals(
                setOf(range("1.1.1.0/24"), range("1.1.2.0/24")),
                evaluator.evaluate(
                    SubnetFilterAst.And(
                        left = SubnetFilterAst.Org(listOf("hetzner")),
                        right = SubnetFilterAst.Country(listOf("de")),
                    ),
                ),
            )
        }

    @Test
    fun or_union() =
        runTest {
            val evaluator = evaluator()

            assertEquals(
                setOf(
                    range("1.1.1.0/24"),
                    range("1.1.2.0/24"),
                    range("5.5.5.0/24"),
                    range("7.7.7.0/24"),
                    range("8.8.8.0/24"),
                    range("9.9.9.0/24"),
                    range("10.10.10.0/24"),
                    range("11.11.11.0/24"),
                    range("12.12.12.0/24"),
                ),
                evaluator.evaluate(
                    SubnetFilterAst.Or(
                        left = SubnetFilterAst.Org(listOf("hetzner")),
                        right = SubnetFilterAst.As(listOf("123")),
                    ),
                ),
            )
        }

    @Test
    fun empty_filter_expression_returns_empty_set() =
        runTest {
            assertEquals(emptySet<IpRange>(), evaluator().evaluate(SubnetFilterDsl.parse("")))
        }

    @Test
    fun ip_metadata_match_accepts_asn_without_subnet_membership() {
        val metadata =
            FakeSubnetMetadataLookup(
                records =
                    listOf(
                        SubnetMetadata(range("8.8.8.0/24"), asn = 15169, org = "Google LLC", country = "US"),
                    ),
                ipToAsn = mapOf("8.8.8.8" to 15169),
            )

        assertEquals(
            true,
            metadata.matchesFilterForIp("8.8.8.8", SubnetFilterDsl.parse("as(15169)")),
        )
    }

    @Test
    fun ip_metadata_match_accepts_org_without_subnet_membership() {
        val metadata =
            FakeSubnetMetadataLookup(
                records =
                    listOf(
                        SubnetMetadata(range("8.8.8.0/24"), asn = 15169, org = "Google LLC", country = "US"),
                    ),
                ipToAsn = mapOf("8.8.8.8" to 15169),
            )

        assertEquals(
            true,
            metadata.matchesFilterForIp("8.8.8.8", SubnetFilterDsl.parse("""org("google")""")),
        )
    }

    @Test
    fun ip_metadata_match_rejects_unmatched_asn_without_subnet_membership() {
        val metadata =
            FakeSubnetMetadataLookup(
                records =
                    listOf(
                        SubnetMetadata(range("1.2.3.0/24"), asn = 12389, org = "Rostelecom", country = "RU"),
                    ),
                ipToAsn = mapOf("1.2.3.4" to 12389),
            )

        assertEquals(
            false,
            metadata.matchesFilterForIp("1.2.3.4", SubnetFilterDsl.parse("as(15169)")),
        )
    }

    private fun evaluator(dns: SubnetFilterDnsResolver = EmptyDnsResolver) =
        SubnetFilterEvaluator(
            geoipDb = fakeGeoipDb(),
            dnsResolver = dns,
        )

    private fun fakeGeoipDb(): SubnetMetadataLookup =
        FakeSubnetMetadataLookup(
            records =
                listOf(
                    SubnetMetadata(range("1.1.1.0/24"), asn = 64500, org = "Hetzner Online GmbH", country = "DE"),
                    SubnetMetadata(range("1.1.2.0/24"), asn = 64500, org = "Hetzner Online GmbH", country = "DE"),
                    SubnetMetadata(range("1.1.3.0/24"), asn = 64499, org = "Example Net", country = "DE"),
                    SubnetMetadata(range("2.2.2.0/24"), asn = 64498, org = "Example Net", country = "FI"),
                    SubnetMetadata(range("1.2.3.0/24"), asn = 64501, org = "DigitalOcean", country = "US"),
                    SubnetMetadata(range("5.6.7.0/24"), asn = 64502, org = "Other Host", country = "NL"),
                    SubnetMetadata(range("5.5.5.0/24"), asn = 199524, org = "Hetzner Cloud", country = "FI"),
                    SubnetMetadata(range("7.7.7.0/24"), asn = 199524, org = "Hetzner Cloud", country = "US"),
                    SubnetMetadata(range("8.8.8.0/24"), asn = 199524, org = "Hetzner Cloud", country = "US"),
                    SubnetMetadata(range("9.9.9.0/24"), asn = 199524, org = "Hetzner Cloud", country = "US"),
                    SubnetMetadata(range("10.10.10.0/24"), asn = 199524, org = "Hetzner Cloud", country = "US"),
                    SubnetMetadata(range("11.11.11.0/24"), asn = 53667, org = "Hetzner USA", country = "US"),
                    SubnetMetadata(range("12.12.12.0/24"), asn = 123, org = "Transit AS", country = "GB"),
                ),
            ipToAsn =
                mapOf(
                    "1.2.3.4" to 199524,
                    "5.6.7.8" to 64502,
                ),
            ipToSubnet =
                mapOf(
                    "1.2.3.4" to range("1.2.3.0/24"),
                    "5.6.7.8" to range("5.6.7.0/24"),
                ),
        )

    private fun range(cidr: String) = IpRange(cidr)
}
