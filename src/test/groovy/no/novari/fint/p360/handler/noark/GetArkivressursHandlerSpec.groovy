package no.novari.fint.p360.handler.noark

import no.fint.event.model.Event
import no.fint.event.model.ResponseStatus
import no.novari.fint.model.administrasjon.personal.PersonalActions
import no.novari.fint.model.arkiv.noark.NoarkActions
import no.novari.fint.model.felles.FellesActions
import no.novari.fint.model.resource.administrasjon.personal.PersonalressursResource
import no.novari.fint.p360.client.FintClient
import no.novari.fint.p360.data.exception.ContactPersonNotFound
import no.novari.fint.p360.data.noark.arkivressurs.ArkivressursFactory
import no.novari.fint.p360.data.noark.arkivressurs.ArkivressursService
import no.novari.fint.p360.data.p360.ContactService
import no.novari.fint.p360.data.utilities.FintUtils
import no.novari.fint.p360.handler.Handler
import no.novari.fint.p360.handler.personal.FiktivPersonalressursHandler
import no.novari.fint.p360.repository.PersonalressursRepository
import no.p360.model.ContactService.ContactPerson
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import reactor.core.publisher.Mono
import spock.lang.Specification

import java.time.Instant

class GetArkivressursHandlerSpec extends Specification {

    def fintClient = Mock(FintClient)
    def contactService = Mock(ContactService)
    def runner = new ApplicationContextRunner()
            .withUserConfiguration(GetArkivressursHandler, ArkivressursService,
                    ArkivressursFactory, PersonalressursRepository, FiktivPersonalressursHandler)
            .withInitializer { context ->
                context.beanFactory.registerSingleton('fintClient', fintClient)
                context.beanFactory.registerSingleton('contactService', contactService)
            }

    def "arkivressurs is enabled only when explicitly configured: #properties"() {
        when:
        runner.withPropertyValues(properties as String[]).run { context ->
            assert context.startupFailure == null
            assert context.containsBean('getArkivressursHandler') == enabled
            assert context.containsBean('arkivressursService') == enabled
            assert context.containsBean('arkivressursFactory') == enabled
            assert context.containsBean('personalressursRepository') == enabled
            def actions = context.getBeansOfType(Handler).values().collectMany { it.actions() as List }
            assert actions.contains(NoarkActions.GET_ALL_ARKIVRESSURS.name()) == enabled
            assert !actions.contains(PersonalActions.GET_ALL_PERSONALRESSURS.name())
            assert !actions.contains(FellesActions.GET_ALL_PERSON.name())
        }

        then:
        (enabled ? 1 : 0) * fintClient.getPersonalressursResources() >> Mono.just([])

        where:
        properties                           | enabled
        []                                   | false
        ['fint.arkiv.arkivressurs=false']      | false
        ['fint.arkiv.arkivressurs=true']       | true
    }

    def "arkivressurs uses the employee number from FINT when fictional employees are disabled"() {
        given:
        def kontakt = new ContactPerson(recno: 200005, email: 'test@example.org')
        def ansatt = new PersonalressursResource(ansattnummer: FintUtils.createIdentifikator('7284'),
                kontaktinformasjon: FintUtils.createKontaktinformasjon(kontakt))
        fintClient.getPersonalressursResources() >> Mono.just([ansatt])
        contactService.getContactPersonsByCategory('recno:1') >> [kontakt]

        expect:
        runner.withPropertyValues('fint.arkiv.arkivressurs=true',
                'fint.administrasjon.fiktiv-personalressurs=false').run { context ->
            def arkivressurs = context.getBean(ArkivressursService).getArkivressurs().findFirst().get()
            assert arkivressurs.personalressurs.first().href.endsWith('/ansattnummer/7284')
            assert !context.containsBean('fiktivPersonalressursHandler')
        }
    }

    def "P360 contacts link arkivressurs, personalressurs and person without a FINT lookup"() {
        given:
        def kontakt = new ContactPerson(recno: 200005, firstName: 'Test', middleName: 'M', lastName: 'Eksempel',
                email: 'test@example.org', active: false, title: 'Test', createdDate: createdDate)
        contactService.getContactPersonsByCategory('recno:1') >> [kontakt]

        when:
        runner.withPropertyValues('fint.arkiv.arkivressurs=true',
                'fint.administrasjon.fiktiv-personalressurs=true').run { context ->
            assert !context.containsBean('personalressursRepository')
            def handlers = context.getBeansOfType(Handler).values()
            def fetch = { action ->
                def event = new Event(action: action)
                handlers.find { it.actions().contains(event.action) }.accept(event)
                assert event.responseStatus == ResponseStatus.ACCEPTED
                assert event.data.size() == 1
                event.data.first()
            }
            def arkivressurs = fetch(NoarkActions.GET_ALL_ARKIVRESSURS)
            def personalressurs = fetch(PersonalActions.GET_ALL_PERSONALRESSURS)
            def person = fetch(FellesActions.GET_ALL_PERSON)

            assert arkivressurs.personalressurs.first().href == '${administrasjon.personal.personalressurs}/ansattnummer/200005'
            assert personalressurs.systemId.identifikatorverdi == '200005'
            assert personalressurs.ansattnummer.identifikatorverdi == '200005'
            assert personalressurs.kontaktinformasjon.epostadresse == kontakt.email
            assert personalressurs.ansettelsesperiode.start.toInstant() == Instant.parse(expectedStart)
            assert personalressurs.personalressurskategori.empty
            assert personalressurs.jobbtittel == null
            assert personalressurs.person.first().href == '${felles.person}/fodselsnummer/00000200005'
            assert person.fodselsnummer.identifikatorverdi == '00000200005'
            assert person.navn.fornavn == 'Test'
            assert person.navn.mellomnavn == null
            assert person.navn.etternavn == 'Eksempel'
            assert person.personalressurs == arkivressurs.personalressurs
        }

        then:
        0 * fintClient._

        where:
        createdDate                | expectedStart
        '2020-04-23T13:30:36'      | '2020-04-23T13:30:36Z'
        '2020-01-22T14:27:00.208Z' | '2020-01-22T14:27:00.208Z'
    }

    def "personal events report errors from P360"() {
        given:
        contactService.getContactPersonsByCategory('recno:1') >> { throw new ContactPersonNotFound('P360 error') }
        def event = new Event(action: FellesActions.GET_ALL_PERSON)

        when:
        runner.withPropertyValues('fint.administrasjon.fiktiv-personalressurs=true').run { context ->
            context.getBean(FiktivPersonalressursHandler).accept(event)
        }

        then:
        event.responseStatus == ResponseStatus.ERROR
        event.message == 'P360 error'
    }
}
