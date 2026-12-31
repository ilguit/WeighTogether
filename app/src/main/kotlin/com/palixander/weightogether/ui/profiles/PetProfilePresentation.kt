package com.palixander.weightogether.ui.profiles

import com.palixander.weightogether.PetBreedCatalog
import com.palixander.weightogether.dogAdultWeightCategoryLabel
import com.palixander.weightogether.isDogAdultWeightCategoryApplicable
import com.palixander.weightogether.formatPartialBirthDate
import com.palixander.weightogether.petBreedLabel
import com.palixander.weightogether.domain.Pet
import com.palixander.weightogether.domain.PartialBirthDate
import com.palixander.weightogether.domain.ageAt
import com.palixander.weightogether.domain.earliestPossibleBirthDate
import com.palixander.weightogether.R
import com.palixander.weightogether.ui.text.UiText
import com.palixander.weightogether.ui.text.pluralUiText
import com.palixander.weightogether.ui.text.uiText
import com.palixander.weightogether.formatPetHeight
import java.util.Locale
import java.time.LocalDate

val EmptyPetProfileSummary: UiText = uiText(R.string.pet_profile_summary_empty)

data class PetProfileSummaryItem(
    val label: UiText,
    val value: UiText,
)

data class PetProfileSummary(
    val items: List<PetProfileSummaryItem>,
) {
    val isEmpty: Boolean
        get() = items.isEmpty()

}

fun petProfileSummary(
    pet: Pet,
    breedCatalog: PetBreedCatalog,
    referenceDate: LocalDate = LocalDate.now(),
    locale: Locale = Locale.getDefault(),
): PetProfileSummary {
    val resolvedBreed = pet.breedId?.let { breedCatalog.resolve(it, pet.species) }
    return PetProfileSummary(
        buildList {
            pet.sex?.let {
                add(PetProfileSummaryItem(uiText(R.string.pet_profile_sex), uiText(if (it == com.palixander.weightogether.domain.PetSex.MALE) R.string.pet_profile_sex_male else R.string.pet_profile_sex_female)))
            }
            resolvedBreed?.let { add(PetProfileSummaryItem(uiText(R.string.pet_profile_breed), petBreedLabel(it))) }
            pet.heightCm?.let {
                add(PetProfileSummaryItem(uiText(R.string.pet_editor_height), UiText.Raw(formatPetHeight(it, locale))))
            }
            pet.birthDate?.let {
                add(PetProfileSummaryItem(uiText(R.string.pet_profile_birth_date), UiText.Raw(formatPartialBirthDate(it))))
                add(PetProfileSummaryItem(uiText(R.string.pet_profile_age), petAgeLabel(it, referenceDate)))
            }
            pet.dogAdultWeightCategory
                ?.takeIf { isDogAdultWeightCategoryApplicable(pet.species, resolvedBreed) }
                ?.let {
                    add(
                        PetProfileSummaryItem(
                            uiText(R.string.pet_profile_weight_category),
                            dogAdultWeightCategoryLabel(it),
                        ),
                    )
                }
        },
    )
}

data class PetAgeGroupUi(
    val key: String,
    val title: UiText,
)

internal data class PetAgeDescriptor(
    val minimum: Long,
    val maximum: Long,
    val unit: AgeUnit,
)

internal fun petAgeDescriptor(
    birthDate: PartialBirthDate,
    referenceDate: LocalDate,
): PetAgeDescriptor {
    val age = birthDate.ageAt(referenceDate)
    return when (birthDate) {
        is PartialBirthDate.Year -> PetAgeDescriptor(age.minimumYears, age.maximumYears, AgeUnit.YEAR)
        is PartialBirthDate.Month -> when {
            age.maximumMonths < AGE_YEAR_THRESHOLD_MONTHS -> PetAgeDescriptor(age.minimumMonths, age.maximumMonths, AgeUnit.MONTH)
            else -> PetAgeDescriptor(age.minimumYears, age.maximumYears, AgeUnit.YEAR)
        }
        is PartialBirthDate.Day -> when {
            age.maximumDays < 14 -> PetAgeDescriptor(age.minimumDays, age.maximumDays, AgeUnit.DAY)
            age.maximumMonths < 3 -> PetAgeDescriptor(age.minimumWeeks, age.maximumWeeks, AgeUnit.WEEK)
            age.maximumMonths < AGE_YEAR_THRESHOLD_MONTHS -> PetAgeDescriptor(age.minimumMonths, age.maximumMonths, AgeUnit.MONTH)
            else -> PetAgeDescriptor(age.minimumYears, age.maximumYears, AgeUnit.YEAR)
        }
    }
}

// Порог перехода от месяцев к годам согласован с точной датой рождения: 24 месяца.
internal const val AGE_YEAR_THRESHOLD_MONTHS = 24L

internal fun petAgeLabel(
    birthDate: PartialBirthDate,
    referenceDate: LocalDate,
): UiText = petAgeLabel(petAgeDescriptor(birthDate, referenceDate))

private fun petAgeLabel(descriptor: PetAgeDescriptor): UiText {
    val unitText = pluralUiText(descriptor.unit.plural, descriptor.maximum.toInt())
    return if (descriptor.minimum == descriptor.maximum) {
        uiText(R.string.pet_profile_age_exact, descriptor.minimum, unitText)
    } else {
        uiText(R.string.pet_profile_age_range, descriptor.minimum, descriptor.maximum, unitText)
    }
}

internal fun petAgeGroup(
    birthDate: PartialBirthDate,
    referenceDate: LocalDate,
): PetAgeGroupUi {
    if (birthDate.earliestPossibleBirthDate().isAfter(referenceDate)) {
        return PetAgeGroupUi(
            key = BEFORE_BIRTH_DATE_AGE_GROUP_KEY,
            title = uiText(R.string.pet_history_age_before_birth),
        )
    }
    val descriptor = petAgeDescriptor(birthDate, referenceDate)
    return PetAgeGroupUi(
        key = "age:${descriptor.unit.name.lowercase()}:${descriptor.minimum}:${descriptor.maximum}",
        title = petAgeLabel(descriptor),
    )
}

internal const val BEFORE_BIRTH_DATE_AGE_GROUP_KEY = "before-birth-date"

internal enum class AgeUnit {
    DAY,
    WEEK,
    MONTH,
    YEAR,
    ;

    val plural: Int
        get() = when (this) {
            DAY -> R.plurals.pet_profile_age_days
            WEEK -> R.plurals.pet_profile_age_weeks
            MONTH -> R.plurals.pet_profile_age_months
            YEAR -> R.plurals.pet_profile_age_years
        }
}
