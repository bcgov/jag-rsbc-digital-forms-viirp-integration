package ca.bc.gov.open.digitalformsapi.viirp.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.NullNode;
import tools.jackson.databind.node.ObjectNode;

class CreateRequestValidationHttpTests extends HttpApiTestSupport {

    private static final List<String> ROUTES = List.of("/prohibitions", "/impoundments");
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final long CREATED_ID = 123456789012345L;
    private static final List<String> REGISTRATION_NAMES =
            List.of("firstGivenNm", "secondGivenNm", "surnameNm", "organizationNm");
    private static final Map<String, String> VIPS_NAMES = Map.ofEntries(
            Map.entry("prohibition", "vipsProhibitionCreate"),
            Map.entry("registration", "vipsRegistrationCreate"),
            Map.entry("impoundment", "vipsImpoundCreate"),
            Map.entry("registrations", "vipsRegistrationCreateArray"),
            Map.entry("vehicle", "vipsVehicleCreate"),
            Map.entry("addresses", "vipsAddressArray"),
            Map.entry("licence", "vipsLicenceObj"),
            Map.entry("policeDetachmentId", "policeDetatchmentId"),
            Map.entry("driverLicenceSeized", "driverLicenceSeizedYN"));
    private static final List<Mutation> INVALID_STRINGS = List.of(
            Mutation.MISSING, Mutation.NULL, Mutation.EMPTY_STRING,
            Mutation.SPACE_ONLY, Mutation.TAB_ONLY, Mutation.NEWLINE_ONLY);

    @ParameterizedTest(name = "{0} {1}: {2}")
    @MethodSource("invalidRequiredFields")
    void requiredFieldIsRejectedBeforeCallingVips(String route, String pointer, Mutation mutation) throws Exception {
        ObjectNode body = validBody(route);
        mutate(body, pointer, mutation);
        assertRejected(route, body, fieldPath(pointer));
    }

    static Stream<Arguments> invalidRequiredFields() {
        return ROUTES.stream().flatMap(route -> requiredFields(route).stream())
                .flatMap(field -> {
                    List<Mutation> mutations = new ArrayList<>(List.of(Mutation.MISSING, Mutation.NULL));
                    switch (field.schema().path("type").asString()) {
                        case "string" -> mutations = INVALID_STRINGS;
                        case "object" -> {
                            if (!field.schema().path("required").isEmpty()) {
                                mutations.add(Mutation.EMPTY_OBJECT);
                            }
                        }
                        case "array" -> {
                            if (field.schema().path("minItems").asInt(0) > 0) {
                                mutations.add(Mutation.EMPTY_ARRAY);
                            }
                        }
                        default -> { }
                    }
                    return mutations.stream().map(mutation -> Arguments.of(field.route(), field.pointer(), mutation));
                });
    }

    @ParameterizedTest
    @ValueSource(strings = {"/prohibitions", "/impoundments"})
    void validControlRequestReachesVips(String route) throws Exception {
        assertAccepted(route, validBody(route));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/prohibitions", "/impoundments"})
    void noticeNumberMustBeExactlyEightDigitsBeforeCallingVips(String route) throws Exception {
        String pointer = route.equals("/prohibitions")
                ? "/prohibition/prohibitionNoticeNo" : "/impoundment/impoundmentNoticeNo";
        for (String value : List.of("123456789", "123456789012", "1234567", "1234ABCD",
                " 1234567", "1234567 ", "+1234567", "1234.567", "12345678\n", "\uFF11".repeat(8))) {
            ObjectNode body = validBody(route);
            set(body, pointer, text(value));
            JsonNode error = assertRejected(route, body, fieldPath(pointer));
            assertEquals(JSON.createArrayNode().add(JSON.createObjectNode()
                    .put("field", fieldPath(pointer))
                    .put("message", "Notice number must contain exactly 8 digits (0-9).")),
                    error.path("errors"));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"/prohibitions", "/impoundments"})
    void eightDigitNoticeNumbersPreserveLeadingZeroes(String route) throws Exception {
        String pointer = route.equals("/prohibitions")
                ? "/prohibition/prohibitionNoticeNo" : "/impoundment/impoundmentNoticeNo";
        for (String value : List.of("00123456", "81000044")) {
            ObjectNode body = validBody(route);
            set(body, pointer, text(value));
            assertEquals(value, assertAccepted(route, body).at(vipsPointer(pointer)).asString());
        }
    }

    @ParameterizedTest
    @MethodSource("boundedCollections")
    void collectionAtOracleLimitReachesVipsUnchanged(String route, String pointer, int limit) throws Exception {
        ObjectNode body = validBody(route);
        ArrayNode values = fillCollection(body, pointer, limit);
        JsonNode submitted = assertAccepted(route, body).at(vipsPointer(pointer));
        assertEquals(limit, submitted.size());
        for (int i = 0; i < limit; i++) {
            if (pointer.equals("/registrations")) {
                assertEquals(values.get(i).path("surnameNm"), submitted.get(i).path("surnameNm"));
                assertEquals(values.get(i).path("addresses").size(),
                        submitted.get(i).path("vipsAddressArray").size());
            } else {
                for (var field : values.get(i).properties()) {
                    assertEquals(field.getValue(), submitted.get(i).path(field.getKey()));
                }
            }
        }
    }

    @ParameterizedTest
    @MethodSource("boundedCollections")
    void collectionAboveOracleLimitIsRejectedWithoutCallingVips(String route, String pointer, int limit)
            throws Exception {
        ObjectNode body = validBody(route);
        fillCollection(body, pointer, limit + 1);
        assertRejected(route, body, fieldPath(pointer));
    }

    static Stream<Arguments> boundedCollections() {
        return Stream.of(
                Arguments.of("/prohibitions", "/registration/addresses", 5),
                Arguments.of("/impoundments", "/registrations/1/addresses", 5),
                Arguments.of("/impoundments", "/registrations", 10));
    }

    private static ArrayNode fillCollection(ObjectNode body, String pointer, int size) {
        ArrayNode values = assertInstanceOf(ArrayNode.class, body.at(pointer));
        JsonNode entry = values.get(0).deepCopy();
        values.removeAll();
        for (int i = 0; i < size; i++) {
            values.add(entry.deepCopy());
        }
        return values;
    }

    @ParameterizedTest
    @ValueSource(strings = {"/prohibitions", "/impoundments"})
    void serverOwnedInputsCanBeOmitted(String route) throws Exception {
        ObjectNode body = validBody(route);
        if (route.equals("/impoundments")) {
            body.remove("priorImpoundmentIds");
            body.withObject("impoundment").remove(List.of("noticeTypeCd", "noticeSubjectCd"));
        } else {
            body.withObject("prohibition").remove("noticeSubjectCd");
        }
        assertServerOwnedValues(route, assertAccepted(route, body));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/prohibitions", "/impoundments"})
    void suppliedRetiredInputsCannotOverrideServerOwnedValues(String route) throws Exception {
        for (JsonNode value : List.of(text("CALLER_VALUE"), NullNode.getInstance(),
                JSON.createArrayNode().add(987), JSON.createObjectNode().put("unexpected", true))) {
            ObjectNode body = validBody(route);
            body.set("documentIds", value);
            body.set("vipsDocumentIdArray", value);
            if (route.equals("/impoundments")) {
                body.set("priorImpoundmentIds", value);
                body.set("vipsImpoundmentArray", value);
                body.withObject("impoundment").set("noticeTypeCd", value);
                body.withObject("impoundment").set("noticeSubjectCd", value);
            } else {
                body.withObject("prohibition").set("noticeSubjectCd", value);
            }
            assertServerOwnedValues(route, assertAccepted(route, body));
        }
    }

    private static void assertServerOwnedValues(String route, JsonNode submitted) {
        assertEquals(JSON.createArrayNode(), submitted.path("vipsDocumentIdArray"));
        assertFalse(submitted.has("documentIds"));
        if (route.equals("/impoundments")) {
            assertEquals("IMP", submitted.at("/vipsImpoundCreate/noticeTypeCd").asString());
            assertEquals("VEHI", submitted.at("/vipsImpoundCreate/noticeSubjectCd").asString());
            assertEquals(JSON.createArrayNode(), submitted.path("vipsImpoundmentArray"));
            assertFalse(submitted.has("priorImpoundmentIds"));
        } else {
            assertEquals("PERS", submitted.at("/vipsProhibitionCreate/noticeSubjectCd").asString());
        }
    }

    @ParameterizedTest
    @MethodSource("requestEnums")
    void everyDocumentedRequestCodeReachesVipsUnchanged(EnumField field) throws Exception {
        for (String value : field.values()) {
            ObjectNode body = validBody(field.route());
            set(body, field.pointer(), text(value));
            assertEquals(value, assertAccepted(field.route(), body).at(vipsPointer(field.pointer())).asString());
        }
    }

    @ParameterizedTest(name = "{0}: {1}")
    @MethodSource("invalidRequestEnums")
    void invalidRequestCodeIsRejectedForItsFieldWithoutCallingVips(EnumField field, JsonNode value)
            throws Exception {
        ObjectNode body = validBody(field.route());
        set(body, field.pointer(), value);
        JsonNode error = assertRejected(field.route(), body, fieldPath(field.pointer()));
        assertEquals(JSON.createArrayNode().add(JSON.createObjectNode()
                .put("field", fieldPath(field.pointer()))
                .put("message", "Must be one of: " + String.join(", ", field.values()) + ".")),
                error.path("errors"));
        assertFalse(error.toString().contains("DO_NOT_ECHO"));
    }

    static Stream<EnumField> requestEnums() {
        return Stream.of(
                new EnumField("/prohibitions", "/prohibition/noticeTypeCd", List.of("UL", "IRP", "ADP")),
                new EnumField("/prohibitions", "/registration/addresses/1/registrationAddressTypeCd",
                        List.of("RES", "MAIL", "BUSI")),
                new EnumField("/impoundments", "/registrations/1/addresses/1/registrationAddressTypeCd",
                        List.of("RES", "MAIL", "BUSI")));
    }

    static Stream<Arguments> invalidRequestEnums() {
        return requestEnums().flatMap(field -> Stream.of(text("DO_NOT_ECHO"),
                text(field.values().getFirst().toLowerCase(Locale.ROOT)), text(" " + field.values().getFirst()),
                text(field.values().getFirst() + " "), text(""),
                JSON.getNodeFactory().numberNode(0), JSON.getNodeFactory().booleanNode(true),
                JSON.createObjectNode(), JSON.createArrayNode().add(field.values().getFirst()))
                .map(value -> Arguments.of(field, value)));
    }

    @ParameterizedTest(name = "{0} {1}: empty array is allowed")
    @MethodSource("emptyAllowedArrays")
    void requiredDoesNotMeanNonemptyUnlessTheContractSaysSo(String route, String pointer) throws Exception {
        ObjectNode body = validBody(route);
        mutate(body, pointer, Mutation.EMPTY_ARRAY);
        assertEquals(JSON.createArrayNode(), assertAccepted(route, body).at(vipsPointer(pointer)));
    }

    static Stream<Arguments> emptyAllowedArrays() {
        return ROUTES.stream().flatMap(route -> requiredFields(route).stream())
                .filter(field -> field.schema().path("type").asString().equals("array")
                        && field.schema().path("minItems").asInt(0) == 0)
                .map(field -> Arguments.of(field.route(), field.pointer()));
    }

    @ParameterizedTest
    @MethodSource("missingRegistrationNames")
    void registrationRequiresAtLeastOneNonblankName(String route, String pointer, boolean blank) throws Exception {
        ObjectNode body = validBody(route);
        ObjectNode registration = assertInstanceOf(ObjectNode.class, body.at(pointer));
        registration.remove(REGISTRATION_NAMES);
        if (blank) {
            registration.put("firstGivenNm", " ").put("secondGivenNm", "\t")
                    .put("surnameNm", "").putNull("organizationNm");
        }
        registration.put("thirdGivenNm", "ANNE");
        String field = fieldPath(pointer);
        JsonNode error = assertRejected(route, body, field);
        assertEquals(JSON.createObjectNode()
                .put("field", field)
                .put("message", "Provide at least one nonblank name: firstGivenNm, secondGivenNm, surnameNm, or organizationNm."),
                error.path("errors").get(0));
    }

    static Stream<Arguments> missingRegistrationNames() {
        return ROUTES.stream().flatMap(route -> registrationPointers(route).stream()
                .flatMap(pointer -> Stream.of(false, true).map(blank -> Arguments.of(route, pointer, blank))));
    }

    @ParameterizedTest
    @MethodSource("singleRegistrationNames")
    void anyOfTheFourNamesCanBeSuppliedAlone(String route, String name) throws Exception {
        ObjectNode body = validBody(route);
        String pointer = registrationPointers(route).getLast();
        ObjectNode registration = assertInstanceOf(ObjectNode.class, body.at(pointer));
        registration.remove(REGISTRATION_NAMES);
        registration.put(name, "HTTP TEST");
        assertEquals("HTTP TEST", assertAccepted(route, body).at(vipsPointer(pointer + "/" + name)).asString());
    }

    static Stream<Arguments> singleRegistrationNames() {
        return ROUTES.stream().flatMap(route -> REGISTRATION_NAMES.stream().map(name -> Arguments.of(route, name)));
    }

    @ParameterizedTest(name = "{0} {1}: organization with {2}")
    @MethodSource("mixedRegistrationNames")
    void personalAndOrganizationNamesAreRejectedBeforeCallingVips(String route, String pointer, String name)
            throws Exception {
        ObjectNode body = validBody(route);
        ObjectNode registration = assertInstanceOf(ObjectNode.class, body.at(pointer));
        registration.remove(REGISTRATION_NAMES);
        registration.put(name, "HTTP TEST").put("organizationNm", "HTTP ORGANIZATION");
        JsonNode error = assertRejected(route, body, fieldPath(pointer));
        assertEquals(JSON.createArrayNode().add(JSON.createObjectNode()
                .put("field", fieldPath(pointer))
                .put("message", "Provide either personal names or organizationNm, not both.")),
                error.path("errors"));
    }

    static Stream<Arguments> mixedRegistrationNames() {
        return ROUTES.stream().flatMap(route -> registrationPointers(route).stream()
                .flatMap(pointer -> Stream.of("firstGivenNm", "secondGivenNm", "thirdGivenNm", "surnameNm")
                        .map(name -> Arguments.of(route, pointer, name))));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/prohibitions", "/impoundments"})
    void whitespaceInTheOppositeNameGroupIsRejectedLikeOracle(String route) throws Exception {
        String pointer = registrationPointers(route).getLast();
        for (boolean organization : List.of(false, true)) {
            ObjectNode body = validBody(route);
            ObjectNode registration = assertInstanceOf(ObjectNode.class, body.at(pointer));
            registration.put("organizationNm", organization ? "HTTP ORGANIZATION" : " ")
                    .put("surnameNm", organization ? " " : "HTTP TEST");
            JsonNode error = assertRejected(route, body, fieldPath(pointer));
            assertEquals("Provide either personal names or organizationNm, not both.",
                    error.at("/errors/0/message").asString());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"/prohibitions", "/impoundments"})
    void emptyOppositeNameGroupRemainsAllowed(String route) throws Exception {
        String pointer = registrationPointers(route).getLast();
        for (boolean organization : List.of(false, true)) {
            ObjectNode body = validBody(route);
            ObjectNode registration = assertInstanceOf(ObjectNode.class, body.at(pointer));
            registration.put("organizationNm", organization ? "HTTP ORGANIZATION" : "")
                    .put("surnameNm", organization ? "" : "HTTP TEST")
                    .putNull("firstGivenNm").putNull("secondGivenNm").putNull("thirdGivenNm");
            JsonNode submitted = assertAccepted(route, body).at(vipsPointer(pointer));
            String name = organization ? "organizationNm" : "surnameNm";
            assertEquals(registration.path(name), submitted.path(name));
        }
    }

    @ParameterizedTest(name = "{0} {1}: {2} licence object is allowed")
    @MethodSource("optionalLicenceObjects")
    void licenceObjectsRemainOptional(String route, String pointer, Mutation mutation) throws Exception {
        ObjectNode body = validBody(route);
        mutate(body, pointer, mutation);
        assertTrue(assertAccepted(route, body).at(vipsPointer(pointer)).isNull());
    }

    static Stream<Arguments> optionalLicenceObjects() {
        return ROUTES.stream().flatMap(route -> registrationPointers(route).stream()
                .flatMap(pointer -> Stream.of(Mutation.MISSING, Mutation.NULL)
                        .map(mutation -> Arguments.of(route, pointer + "/licence", mutation))));
    }

    @ParameterizedTest(name = "{0}: {1}")
    @MethodSource("invalidImpoundmentLicences")
    void suppliedImpoundmentLicenceRequiresANumberInEveryRegistration(String pointer, Mutation mutation)
            throws Exception {
        ObjectNode body = validBody("/impoundments");
        mutate(body, pointer, mutation);
        assertRejected("/impoundments", body, fieldPath(pointer));
    }

    static Stream<Arguments> invalidImpoundmentLicences() {
        return registrationPointers("/impoundments").stream().flatMap(pointer -> Stream.concat(
                INVALID_STRINGS.stream().map(mutation ->
                        Arguments.of(pointer + "/licence/driverLicenceNo", mutation)),
                Stream.of(Arguments.of(pointer + "/licence", Mutation.EMPTY_OBJECT))));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1})
    void nullImpoundmentRegistrationIsRejectedAtEveryPosition(int index) throws Exception {
        ObjectNode body = validBody("/impoundments");
        body.withArray("registrations").set(index, NullNode.getInstance());
        assertRejected("/impoundments", body, "registrations[" + index + "]");
    }

    @ParameterizedTest(name = "{0} {1} = {2}")
    @MethodSource("invalidTemporalValues")
    void invalidDateOrDateTimeIsRejectedForItsFieldBeforeCallingVips(String route, String pointer, JsonNode value,
            String message) throws Exception {
        ObjectNode body = validBody(route);
        set(body, pointer, value);
        JsonNode error = responseJson(request("POST", route, body.toString(), AUTH), 400);
        assertEquals("Request validation failed.", error.path("detail").asString());
        assertEquals(JSON.createArrayNode().add(JSON.createObjectNode()
                .put("field", fieldPath(pointer)).put("message", message)), error.path("errors"));
        if (value.isString() && !value.asString().isBlank()) {
            assertFalse(error.toString().contains(value.asString()), "Errors must not echo the submitted value");
        }
        assertTrue(vips.requests.isEmpty(), "Invalid requests must not reach VIPS, including the notice lookup");
    }

    static Stream<Arguments> invalidTemporalValues() {
        Map<String, List<JsonNode>> invalid = Map.of(
                "date", List.of(text("2026-02-29"), text("2026-13-01"), text("2026-11-5"), text("05/11/2026"),
                        text("2026-11-05T00:00:00.000-07:00"), text(""), text(" "),
                        JSON.getNodeFactory().numberNode(20261105), JSON.createArrayNode().add("2026-11-05")),
                "date-time", List.of(text("2026-11-05T01:30:00"), text("2026-11-05T01:30-07:00"),
                        text("2026-11-05"), text("2026-11-05 01:30:00-07:00"), text("2026-11-05T24:00:00-07:00"),
                        text("2026-11-05T01:30:00-0700"), text("2026-11-05T01:30:00.1234567890-07:00"),
                        text("2026-11-05T01:30:00+18:30"), text(""),
                        JSON.getNodeFactory().numberNode(1793867400L), JSON.createObjectNode()));
        Map<String, String> messages = Map.of(
                "date", "Must be a date in YYYY-MM-DD format.",
                "date-time", "Must be an RFC 3339 date-time with seconds and Z or a numeric UTC offset.");
        return ROUTES.stream().flatMap(route -> temporalFields(route).stream())
                .flatMap(field -> invalid.get(field.format()).stream().map(value ->
                        Arguments.of(field.route(), field.pointer(), value, messages.get(field.format()))));
    }

    @ParameterizedTest(name = "{0} is sent to VIPS as {1}")
    @CsvSource({
            "2025-12-15, 2025-12-15T00:00:00.000-08:00",
            "2026-07-01, 2026-07-01T00:00:00.000-07:00",
            "2026-12-15, 2026-12-15T00:00:00.000-07:00",
            "2028-02-29, 2028-02-29T00:00:00.000-07:00"})
    void datesAreSentToVipsAsMidnightBcTime(String date, String vipsTimestamp) throws Exception {
        for (String route : ROUTES) {
            List<TemporalField> dates = temporalFields(route).stream()
                    .filter(field -> field.format().equals("date")).toList();
            ObjectNode body = validBody(route);
            dates.forEach(field -> set(body, field.pointer(), text(date)));
            JsonNode submitted = assertAccepted(route, body);
            dates.forEach(field -> assertEquals(vipsTimestamp,
                    submitted.at(vipsPointer(field.pointer())).asString(), route + field.pointer()));
        }
    }

    @ParameterizedTest(name = "{0} is sent to VIPS as {1}")
    @CsvSource({
            "2026-11-05T01:30:00-07:00, 2026-11-05T01:30:00.000-07:00",
            "2026-11-05T08:30:00Z, 2026-11-05T08:30:00.000Z",
            "2026-11-05T14:00:00.5+05:30, 2026-11-05T14:00:00.500+05:30",
            "2025-12-15T23:59:59.123456789-08:00, 2025-12-15T23:59:59.123-08:00"})
    void dateTimesKeepTheirOffsetAndMillisecondsWhenSentToVips(String dateTime, String vipsTimestamp)
            throws Exception {
        List<TemporalField> dateTimes = temporalFields("/prohibitions").stream()
                .filter(field -> field.format().equals("date-time")).toList();
        assertFalse(dateTimes.isEmpty());
        ObjectNode body = validBody("/prohibitions");
        dateTimes.forEach(field -> set(body, field.pointer(), text(dateTime)));
        JsonNode submitted = assertAccepted("/prohibitions", body);
        dateTimes.forEach(field -> assertEquals(vipsTimestamp,
                submitted.at(vipsPointer(field.pointer())).asString(), field.pointer()));
    }

    @ParameterizedTest(name = "{0} {1}: {2} characters")
    @MethodSource("vipsColumnLengths")
    void stringLengthsMatchTheVipsColumns(String route, String pointer, int maxLength) throws Exception {
        ObjectNode body = validBody(route);
        set(body, pointer, text("X".repeat(maxLength)));
        assertEquals("X".repeat(maxLength), assertAccepted(route, body).at(vipsPointer(pointer)).asString());
        set(body, pointer, text("X".repeat(maxLength + 1)));
        assertRejected(route, body, fieldPath(pointer));
    }

    static Stream<Arguments> vipsColumnLengths() {
        return Stream.of(
                Arguments.of("/prohibitions", "/registration/licence/driverLicenceNo", 20),
                Arguments.of("/prohibitions", "/prohibition/cityNm", 30),
                Arguments.of("/prohibitions", "/prohibition/provinceCd", 2),
                Arguments.of("/prohibitions", "/prohibition/streetDetailsTxt", 4000),
                Arguments.of("/prohibitions", "/prohibition/policeOfficerNm", 60),
                Arguments.of("/prohibitions", "/prohibition/policeOfficerNo", 30),
                Arguments.of("/impoundments", "/impoundment/driverLicenceNo", 20),
                Arguments.of("/impoundments", "/registrations/1/licence/driverLicenceNo", 20),
                Arguments.of("/impoundments", "/impoundment/policeOfficerNm", 60));
    }

    /** Translates a public request pointer to the property names VIPS WS binds. */
    private static String vipsPointer(String pointer) {
        return Stream.of(pointer.split("/", -1)).map(segment -> VIPS_NAMES.getOrDefault(segment, segment))
                .collect(Collectors.joining("/"));
    }

    private static String fieldPath(String pointer) {
        return pointer.substring(1).replaceAll("/(\\d+)", "[$1]").replace('/', '.');
    }

    private JsonNode assertRejected(String route, ObjectNode body, String expectedField) throws Exception {
        JsonNode error = responseJson(request("POST", route, body.toString(), AUTH), 400);
        assertEquals("Request validation failed.", error.path("detail").asString());
        List<String> fields = new ArrayList<>();
        error.path("errors").forEach(validation -> fields.add(validation.path("field").asString()));
        assertTrue(fields.stream().anyMatch(field -> field.equals(expectedField)
                || field.startsWith(expectedField + ".")), error.toString());
        assertTrue(vips.requests.isEmpty(), "Invalid requests must not reach VIPS, including the notice lookup");
        return error;
    }

    private JsonNode assertAccepted(String route, ObjectNode body) throws Exception {
        String type = route.substring(1, route.length() - 1);
        availableNotice();
        vips.enqueue(200, JSON.createObjectNode().put("respCd", 0).put(type + "Id", CREATED_ID).toString());
        JsonNode response = responseJson(request("POST", route, body.toString(), AUTH), 201);
        assertEquals(CREATED_ID, response.path(type + "Id").asLong());
        String noticePointer = route.equals("/prohibitions")
                ? "/prohibition/prohibitionNoticeNo" : "/impoundment/impoundmentNoticeNo";
        checkedNotice(type, body.at(noticePointer).asString());
        return json.readTree(downstream("POST", "/cases" + route).body());
    }

    private static List<RequiredField> requiredFields(String route) {
        List<RequiredField> fields = new ArrayList<>();
        collectRequiredFields(route, requestSchema(route), validBody(route), "", fields);
        assertFalse(fields.isEmpty(), "No required fields discovered for " + route);
        return fields;
    }

    private static JsonNode requestSchema(String route) {
        return CONTRACT_JSON.path("paths").path(route).path("post").path("requestBody")
                .path("content").path("application/json").path("schema");
    }

    private static List<TemporalField> temporalFields(String route) {
        List<TemporalField> fields = new ArrayList<>();
        collectTemporalFields(route, requestSchema(route), validBody(route), "", fields);
        assertFalse(fields.isEmpty(), "No date or date-time fields discovered for " + route);
        return fields;
    }

    /** Fields inside arrays are found only at the positions the fixture populates. */
    private static void collectTemporalFields(String route, JsonNode schema, JsonNode sample, String pointer,
            List<TemporalField> fields) {
        schema = resolveSchema(schema);
        String format = schema.path("format").asString();
        if (format.equals("date") || format.equals("date-time")) {
            fields.add(new TemporalField(route, pointer, format));
        } else if (schema.path("type").asString().equals("array")) {
            for (int i = 0; i < sample.size(); i++) {
                collectTemporalFields(route, schema.path("items"), sample.get(i), pointer + "/" + i, fields);
            }
        } else if (schema.path("type").asString().equals("object")) {
            for (var property : schema.path("properties").properties()) {
                collectTemporalFields(route, property.getValue(), sample.path(property.getKey()),
                        pointer + "/" + property.getKey(), fields);
            }
        }
    }

    private static void collectRequiredFields(String route, JsonNode schema, JsonNode sample, String pointer,
            List<RequiredField> fields) {
        schema = resolveSchema(schema);
        if (schema.path("type").asString().equals("array")) {
            ArrayNode array = assertInstanceOf(ArrayNode.class, sample, "Fixture must populate " + route + pointer);
            assertFalse(array.isEmpty(), "Fixture needs object-array entries to exercise " + route + pointer);
            for (int i = 0; i < array.size(); i++) {
                collectRequiredFields(route, schema.path("items"), array.get(i), pointer + "/" + i, fields);
            }
            return;
        }

        assertEquals("object", schema.path("type").asString(), "Expected an object schema at " + route + pointer);
        ObjectNode object = assertInstanceOf(ObjectNode.class, sample, "Fixture must populate " + route + pointer);
        JsonNode properties = schema.path("properties");
        for (JsonNode required : schema.path("required")) {
            String name = required.asString();
            assertTrue(object.hasNonNull(name), "Fixture is missing required field " + route + pointer + "/" + name);
            fields.add(new RequiredField(route, pointer + "/" + name, resolveSchema(properties.path(name))));
        }
        for (var property : properties.properties()) {
            JsonNode childSchema = resolveSchema(property.getValue());
            String type = childSchema.path("type").asString();
            if (type.equals("object") || (type.equals("array")
                    && resolveSchema(childSchema.path("items")).path("type").asString().equals("object"))) {
                collectRequiredFields(route, childSchema, object.path(property.getKey()),
                        pointer + "/" + property.getKey(), fields);
            }
        }
    }

    private static JsonNode resolveSchema(JsonNode schema) {
        if (schema.has("$ref")) {
            String ref = schema.path("$ref").asString();
            assertTrue(ref.startsWith("#/"), "Expected a local contract reference: " + ref);
            schema = CONTRACT_JSON.at(ref.substring(1));
        }
        assertTrue(schema.isObject(), "Missing contract schema");
        return schema;
    }

    private static ObjectNode validBody(String route) {
        String fixture = switch (route) {
            case "/prohibitions" -> ProhibitionsHttpTests.BODY;
            case "/impoundments" -> ImpoundmentsHttpTests.BODY;
            default -> throw new IllegalArgumentException("Unknown create route: " + route);
        };
        ObjectNode body = JSON.readValue(fixture, ObjectNode.class);
        if (route.equals("/prohibitions")) {
            addAddresses(assertInstanceOf(ObjectNode.class, body.path("registration")));
        } else {
            ArrayNode registrations = body.withArray("registrations");
            ObjectNode second = assertInstanceOf(ObjectNode.class, registrations.get(0)).deepCopy();
            second.put("registrationRoleCd", "DRVR").put("surnameNm", "SECOND HTTP TEST");
            registrations.add(second);
            for (JsonNode registration : registrations) {
                addAddresses(assertInstanceOf(ObjectNode.class, registration));
            }
        }
        return body;
    }

    private static void addAddresses(ObjectNode registration) {
        ArrayNode addresses = registration.putArray("addresses");
        addresses.addObject().put("registrationAddressTypeCd", "RES");
        addresses.addObject().put("registrationAddressTypeCd", "MAIL");
    }

    private static List<String> registrationPointers(String route) {
        return route.equals("/prohibitions") ? List.of("/registration")
                : IntStream.range(0, validBody(route).path("registrations").size())
                        .mapToObj(i -> "/registrations/" + i).toList();
    }

    private static void mutate(ObjectNode body, String pointer, Mutation mutation) {
        int separator = pointer.lastIndexOf('/');
        ObjectNode parent = assertInstanceOf(ObjectNode.class, body.at(pointer.substring(0, separator)));
        String name = pointer.substring(separator + 1);
        assertTrue(parent.has(name), "Cannot mutate missing fixture property: " + pointer);
        switch (mutation) {
            case MISSING -> parent.remove(name);
            case NULL -> parent.putNull(name);
            case EMPTY_STRING -> parent.put(name, "");
            case SPACE_ONLY -> parent.put(name, " ");
            case TAB_ONLY -> parent.put(name, "\t");
            case NEWLINE_ONLY -> parent.put(name, "\n");
            case EMPTY_OBJECT -> parent.putObject(name);
            case EMPTY_ARRAY -> parent.putArray(name);
        }
    }

    private static void set(ObjectNode body, String pointer, JsonNode value) {
        int separator = pointer.lastIndexOf('/');
        assertInstanceOf(ObjectNode.class, body.at(pointer.substring(0, separator)),
                "Fixture must populate the parent of " + pointer).set(pointer.substring(separator + 1), value);
    }

    private static JsonNode text(String value) {
        return JSON.getNodeFactory().stringNode(value);
    }

    private record RequiredField(String route, String pointer, JsonNode schema) { }

    private record TemporalField(String route, String pointer, String format) { }

    private record EnumField(String route, String pointer, List<String> values) { }

    enum Mutation {
        MISSING, NULL, EMPTY_STRING, SPACE_ONLY, TAB_ONLY, NEWLINE_ONLY, EMPTY_OBJECT, EMPTY_ARRAY
    }
}
