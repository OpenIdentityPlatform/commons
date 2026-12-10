Common Self Service
-------------------
The purpose of the commons self service (CSS) project is to provide a common approach to forgotten password and user registration.

More information can be found here: https://wikis.forgerock.org/confluence/display/COMPLAN/CSS+-+Commons+Self+Service


Deploying the demo application
------------------------------
Use JDK 11 or newer to run the example with the Jetty Maven plugin. From the
Commons repository root, build and install the example and its dependencies:

    mvn -pl :example -am clean install

Then to get it running:

    mvn -pl :example jetty:run

The demo uses `smtp.gmail.com:587` by default. To test the email verification
step, pass `-Dmailserver.username` and `-Dmailserver.password` to `jetty:run`
with your SMTP credentials. To use another SMTP server, update `host` and `port`
under `mailserver` in `commons/selfservice/example/src/main/resources/config.json`,
then rerun the build and install command above.

The SMTP server must support SMTP AUTH over STARTTLS and present a certificate
that the JVM trusts and that matches the configured hostname. The demo starts
without opening an SMTP connection. Email verification fails at send time with
a plain local mail catcher that lacks these capabilities.

Jetty listens on localhost. Once the service is running, open the demo at

    http://localhost:9999/example/

First it is necessary to go through the self registration process to create some users. Once a user is created the password reset can be played with.

To query all demo users run:

    curl --request GET \
      --url 'http://localhost:9999/example/selfservice/internal/users?_queryFilter=true' \
      --header 'content-type: application/json'
