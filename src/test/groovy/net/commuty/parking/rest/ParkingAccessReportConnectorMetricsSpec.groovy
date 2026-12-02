package net.commuty.parking.rest

import net.commuty.parking.http.CredentialsException
import net.commuty.parking.http.HttpRequestException
import org.mockserver.verify.VerificationTimes

import static java.net.HttpURLConnection.HTTP_OK
import static org.mockserver.model.HttpRequest.request
import static org.mockserver.model.HttpResponse.response

class ParkingAccessReportConnectorMetricsSpec extends RestWithAuthSpec {

    // Any bytes: this client never decodes the metrics.
    byte[] metrics = [10, 3, 1, 2, 3, 0, -1, 127] as byte[]

    def metricsRequest() {
        request()
                .withMethod("POST")
                .withPath("/v2/connector-metrics")
    }

    def mockConnectorMetricsRoute() {
        mockServer.when(
                metricsRequest().withHeader("Authorization", tokenHeader)
        ).respond(
                response().withStatusCode(HTTP_OK)
        )
    }

    def """
        reportConnectorMetrics(null or empty metrics)
        throws an error
        """() {
        when:
        parkingAccess.reportConnectorMetrics(invalidMetrics)

        then:
        thrown(IllegalArgumentException)

        where:
        invalidMetrics << [null, new byte[0]]
    }

    def """
        reportConnectorMetrics(valid metrics)
        sends them compressed as protobuf
        """() {
        given:
        mockConnectorMetricsRoute()

        when:
        parkingAccess.reportConnectorMetrics(metrics)

        then:
        def submittedRequests = mockServer.retrieveRecordedRequests(metricsRequest())
        submittedRequests.size() == 1
        with(submittedRequests.first()) {
            it.getFirstHeader("Content-Type") == "application/x-protobuf"
            it.getFirstHeader("Content-Encoding") == "gzip"
            it.getFirstHeader("Authorization") == tokenHeader
            // the mock server has already decompressed the body
            it.bodyAsRawBytes == metrics
        }
    }

    def """
        reportConnectorMetrics(valid metrics)
        token is invalid then refreshed
        no exception is thrown
        """() {
        given:
        authReturnsExpiredTokenOnceThenValidToken()
        mockConnectorMetricsRoute()

        when:
        parkingAccess.reportConnectorMetrics(metrics)

        then:
        noExceptionThrown()
        mockServer.verify(metricsRequest().withHeader("Authorization", tokenHeader), VerificationTimes.once())
    }

    def """
        reportConnectorMetrics(valid metrics)
        credentials are invalid
        throws an error
        """() {
        given:
        authReturnsInvalidCredentials()

        when:
        parkingAccess.reportConnectorMetrics(metrics)

        then:
        thrown(CredentialsException)
    }

    def """
        reportConnectorMetrics(valid metrics)
        api refuses the metrics
        throws an error without any retry
        """() {
        given:
        mockServer.when(
                metricsRequest().withHeader("Authorization", tokenHeader)
        ).respond(
                response("""{"reason": "$reason", "message": "refused"}""").withStatusCode(status)
        )

        when:
        parkingAccess.reportConnectorMetrics(metrics)

        then:
        def exception = thrown(HttpRequestException)
        exception.httpResponseCode == status
        exception.errorResponse.reason == reason
        exception.tooManyRequests == tooManyRequests
        exception.serviceUnavailable == serviceUnavailable
        mockServer.verify(metricsRequest(), VerificationTimes.once())

        where:
        status | reason                       | tooManyRequests | serviceUnavailable
        400    | "unsupported_temporality"    | false           | false
        413    | "payload_too_large"          | false           | false
        429    | "too_many_requests"          | true            | false
        503    | "connector_metrics_disabled" | false           | true
    }
}
