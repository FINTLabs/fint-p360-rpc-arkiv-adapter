package no.novari.fint.p360.handler.personal;

import no.fint.event.model.Event;
import no.fint.event.model.ResponseStatus;
import no.novari.fint.model.administrasjon.personal.PersonalActions;
import no.novari.fint.model.administrasjon.personal.Personalressurs;
import no.novari.fint.model.felles.FellesActions;
import no.novari.fint.model.felles.Person;
import no.novari.fint.model.felles.kompleksedatatyper.Personnavn;
import no.novari.fint.model.resource.FintLinks;
import no.novari.fint.model.resource.Link;
import no.novari.fint.model.resource.administrasjon.personal.PersonalressursResource;
import no.novari.fint.model.resource.felles.PersonResource;
import no.novari.fint.p360.data.exception.ContactPersonNotFound;
import no.novari.fint.p360.data.p360.ContactService;
import no.novari.fint.p360.data.utilities.FintUtils;
import no.novari.fint.p360.handler.Handler;
import no.p360.model.ContactService.ContactPerson;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.util.Set;

@Service
@ConditionalOnProperty(name = "fint.administrasjon.fiktiv-personalressurs", havingValue = "true")
public class FiktivPersonalressursHandler implements Handler {
    @Autowired
    private ContactService contactService;

    @Override
    public Set<String> actions() {
        return Set.of(PersonalActions.GET_ALL_PERSONALRESSURS.name(), FellesActions.GET_ALL_PERSON.name());
    }

    @Override
    public void accept(Event<FintLinks> response) {
        boolean hentPerson = FellesActions.GET_ALL_PERSON.name().equals(response.getAction());
        try {
            for (ContactPerson kontakt : contactService.getContactPersonsByCategory("recno:1")) {
                String recno = kontakt.getRecno().toString();
                String fodselsnummer = StringUtils.leftPad(recno, 11, '0');
                response.addData(hentPerson
                        ? person(kontakt, recno, fodselsnummer)
                        : personalressurs(kontakt, recno, fodselsnummer));
            }
            response.setResponseStatus(ResponseStatus.ACCEPTED);
        } catch (ContactPersonNotFound e) {
            response.setResponseStatus(ResponseStatus.ERROR);
            response.setMessage(e.getMessage());
        }
    }

    private PersonalressursResource personalressurs(ContactPerson kontakt, String recno, String fodselsnummer) {
        PersonalressursResource personalressurs = new PersonalressursResource();
        personalressurs.setSystemId(FintUtils.createIdentifikator(recno));
        personalressurs.setAnsattnummer(FintUtils.createIdentifikator(recno));
        personalressurs.setKontaktinformasjon(FintUtils.createKontaktinformasjon(kontakt));
        if (StringUtils.isNotBlank(kontakt.getCreatedDate())) {
            personalressurs.setAnsettelsesperiode(
                    FintUtils.createPeriode(FintUtils.parseIsoDate(kontakt.getCreatedDate())));
        }
        personalressurs.addPerson(Link.with(Person.class, "fodselsnummer", fodselsnummer));
        return personalressurs;
    }

    private PersonResource person(ContactPerson kontakt, String recno, String fodselsnummer) {
        Personnavn navn = new Personnavn();
        navn.setFornavn(kontakt.getFirstName());
        navn.setEtternavn(kontakt.getLastName());

        PersonResource person = new PersonResource();
        person.setNavn(navn);
        person.setFodselsnummer(FintUtils.createIdentifikator(fodselsnummer));
        person.addPersonalressurs(Link.with(Personalressurs.class, "ansattnummer", recno));
        return person;
    }
}
