## Digital Forms VI IRP VIPS Integration [![Lifecycle:Maturing](https://img.shields.io/badge/Lifecycle-Maturing-007EC6)](<Redirect-URL>) [![CI Checks for API](https://github.com/bcgov/jag-rsbc-digital-forms-viirp-integration/actions/workflows/build_check.yml/badge.svg)](https://github.com/bcgov/jag-rsbc-digital-forms-viirp-integration/actions/workflows/build_check.yml)

This is the digitalforms level (root) of this project.

### Built With

- [Maven](https://maven.apache.org/) - Dependency Management
- [JDK](https://adoptium.net/temurin/releases/?version=21) - Java Platform, Standard Edition 21 Development Kit
- [Spring Boot 4](https://spring.io/projects/spring-boot) - Framework to ease the bootstrapping and development of new Spring Applications
- [git](https://git-scm.com/) - Free and Open-Source distributed version control system
- [Swagger](https://swagger.io/) - Open-Source software framework backed by a large ecosystem of tools that helps developers design, build, document, and consume RESTful Web services.

### External Tools Used

- [Postman](https://www.getpostman.com/) - API Development Environment (Testing Documentation)
 
## Technical Overview

| Layer              | Technology                |
| ------------------ | ------------------------- |
| Service            | Java, SpringFramework     |
| Test framework     | TBD						 |
| Application Server | Spring Boot / Tomcat      |
| Runtime            | BC DevOps OpenShift      |

### Running the application


**1. Using Eclipse or Spring Tool Suite 4 (STS4)**

- Import as a Maven project from digitalforms (parent) level. Dependent API and Specification modules should load automatically.

- Create a run configuration for the parent POM:  

	- clean install

- Launch the **digitalforms-api** from the Boot Dashboard or from a new run configuration with target of:

	- spring-boot:run 

**2. Using command line**

From the **digitalforms** (parent) level, run: 
```
mvn clean install
```

Then, from the **digitalforms-api** level, run:
```
mvn spring-boot:run
```

Note: This API uses submodules which should be updated before running the API: 

```
 git submodule update --init 
```

### Security

API requests need a DIAM (Keycloak) OAuth 2.0 client-credentials access token, sent as
`Authorization: Bearer <access_token>`. Basic authentication is no longer accepted.

See digitalforms-api README.md, *Security*

### Actuator

See digitalforms-api README.md, *API Services*. 

### Notice numbers

Every endpoint accepting a notice number requires exactly eight digits (`0`-`9`),
including its prefix. This includes creating and retrieving notices, listing their
documents, and uploading documents. Send notice numbers in JSON as strings to preserve leading zeroes.
Invalid notice numbers return HTTP 400 with a single field-specific format/length error,
`Notice number must contain exactly 8 digits (0-9).`, before any
VIPS lookup, create, or document-storage request. This matches the VIPS UI's length and
numeric-format rules. Legacy notices with invalid numbers must be corrected before
they can be accessed through these endpoints.

## Splunk

| Environment variable | Value     |
| ---------- | --------- |
| `SPLUNK_URL` | Splunk HEC url |
| `SPLUNK_TOKEN_VIPS` | token |

### Remote dependency 

For prohibition creation, send `noticeServedDt`, `noticeTypeCd`, and `originalCauseCd`, not `effectiveDt`. VIPS WS calculates the effective date on save; it remains available when reading a prohibition. Deploy VIPS WS with support for server-side calculation before deploying this API change.

This API contains a shared dependency, jag-vips-client, used by other projects including DPS and Digital Forms, Reviews.
Endpoint and user / password data must be set as environmental variables if running locally or set as Openshift secrets when in deployed in DEV/TEST/PROD environments. 
  
| jag-vips-client Environment Variables | Value     |
| ---------- | --------- |
| `DIGITALFORMS_VIPSORDS_BASEPATH` | ORDS base endpoint |
| `DIGITALFORMS_VIPSORDS_PASSWORD` | ORDS password |
| `DIGITALFORMS_VIPSORDS_USER` | ORDS user |

For a complete listing of environmental variables see the API, README.md (https://github.com/bcgov/jag-rsbc-digital-forms-viirp-integration/blob/release/1.0/digitalforms-api/README.md)




