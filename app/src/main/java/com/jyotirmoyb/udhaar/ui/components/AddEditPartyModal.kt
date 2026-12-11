package com.jyotirmoyb.udhaar.ui.components

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.jyotirmoyb.udhaar.R
import com.jyotirmoyb.udhaar.data.CurrencyType
import com.jyotirmoyb.udhaar.data.PartyEntity
import com.jyotirmoyb.udhaar.ui.icons.UdhaarIcons
import com.jyotirmoyb.udhaar.ui.theme.BorderGrey
import com.jyotirmoyb.udhaar.ui.theme.PureBlack
import com.jyotirmoyb.udhaar.ui.theme.PureWhite
import com.jyotirmoyb.udhaar.ui.theme.SecondaryInkGrey
import com.jyotirmoyb.udhaar.ui.theme.SubtleSurfaceGrey

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddEditPartyModal(
    initialParty: PartyEntity?,
    enabledCurrencies: List<CurrencyType>,
    defaultCurrency: CurrencyType,
    onSave: (PartyEntity) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current

    var name by rememberSaveable { mutableStateOf(initialParty?.name ?: "") }
    var phoneNumber by rememberSaveable { mutableStateOf(initialParty?.phoneNumber ?: "") }
    var alternatePhoneNumber by rememberSaveable { mutableStateOf(initialParty?.alternatePhoneNumber ?: "") }
    var upiId by rememberSaveable { mutableStateOf(initialParty?.upiId ?: "") }
    var email by rememberSaveable { mutableStateOf(initialParty?.email ?: "") }
    var tagOrNotes by rememberSaveable { mutableStateOf(initialParty?.tagOrNotes ?: "") }
    var notes by rememberSaveable { mutableStateOf(initialParty?.notes ?: "") }
    var photoUri by rememberSaveable { mutableStateOf(initialParty?.photoUri ?: "") }
    var preferredCurrency by rememberSaveable {
        mutableStateOf(
            initialParty?.preferredCurrency?.takeIf { it in enabledCurrencies }
                ?: defaultCurrency
        )
    }
    var language by rememberSaveable { mutableStateOf(initialParty?.language ?: "en") }
    var quietHoursOverride by rememberSaveable { mutableStateOf(initialParty?.quietHoursOverride ?: false) }
    var errorText by rememberSaveable { mutableStateOf<String?>(null) }
    var showMoreDetails by rememberSaveable { mutableStateOf(false) }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            photoUri = uri.toString()
        }
    }

    val contactPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        com.jyotirmoyb.udhaar.util.ContactPickerHelper.handleContactPickerResult(
            context = context,
            result = result
        ) { pickedName, pickedPhone ->
            if (pickedName.isNotBlank()) {
                name = pickedName
                errorText = null
            }
            if (pickedPhone.isNotBlank()) {
                phoneNumber = pickedPhone
            }
        }
    }

    val textFieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = PureBlack,
        unfocusedBorderColor = BorderGrey,
        focusedLabelColor = PureBlack,
        unfocusedLabelColor = SecondaryInkGrey,
        cursorColor = PureBlack,
        focusedContainerColor = PureWhite,
        unfocusedContainerColor = SubtleSurfaceGrey
    )

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val languages = remember {
        listOf(
            "en" to "English",
            "hi" to "हिन्दी",
            "bn" to "বাংলা",
            "as" to "অসমীয়া",
            "ne" to "नेपाली"
        )
    }

    val collapsedMoreSummary = remember(alternatePhoneNumber, upiId, email, notes, language, quietHoursOverride) {
        val parts = mutableListOf<String>()
        if (alternatePhoneNumber.isNotBlank()) parts.add("Alt phone")
        if (upiId.isNotBlank()) parts.add("UPI set")
        if (email.isNotBlank()) parts.add("Email")
        if (notes.isNotBlank()) parts.add("Note")
        if (language != "en") {
            languages.firstOrNull { it.first == language }?.second?.let { parts.add(it) }
        }
        if (quietHoursOverride) parts.add("Quiet override")
        parts.joinToString(" • ")
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = PureWhite,
        contentColor = PureBlack,
        contentWindowInsets = { WindowInsets.navigationBars.union(WindowInsets.ime) }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 600.dp)
                .align(Alignment.CenterHorizontally)
                .imePadding()
                .navigationBarsPadding()
        ) {
            // Compact Sticky Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (initialParty == null) {
                        stringResource(R.string.ui_str_add_party_to_directory_b2e803)
                    } else {
                        stringResource(R.string.ui_str_edit_party_profile_728a8a)
                    },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = PureBlack,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                AppIconButton(
                    onClick = onDismiss,
                    testTag = "close_party_modal_button"
                ) {
                    Icon(Icons.Default.Close, contentDescription = stringResource(R.string.cd_close), tint = PureBlack)
                }
            }

            HorizontalDivider(color = BorderGrey, thickness = 1.dp)

            // Compact Scrollable Form
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val currentErrorText = errorText
                if (currentErrorText != null) {
                    Text(
                        text = currentErrorText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.Bold
                    )
                }

                // Compact Avatar + Name + Import Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(role = Role.Button) {
                                photoPickerLauncher.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                )
                            }
                            .padding(2.dp)
                            .testTag("party_pick_photo_button")
                    ) {
                        if (photoUri.isNotBlank()) {
                            AsyncImage(
                                model = photoUri,
                                contentDescription = stringResource(R.string.ui_str_contact_avatar_photo_0e492b),
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .border(1.dp, BorderGrey, CircleShape)
                            )
                        } else {
                            val init = name.trim().take(1).uppercase()
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .background(PureBlack, CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = init.ifEmpty { stringResource(R.string.ui_str_symbol_5bab61) },
                                    style = MaterialTheme.typography.titleMedium,
                                    color = PureWhite,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                        Text(
                            text = stringResource(R.string.party_modal_photo_tap_hint),
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp),
                            color = SecondaryInkGrey,
                            maxLines = 1
                        )
                    }

                    OutlinedTextField(
                        value = name,
                        onValueChange = {
                            name = it
                            errorText = null
                        },
                        label = { Text(stringResource(R.string.ui_str_contact_party_name_197908)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                        colors = textFieldColors,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("party_modal_name_input")
                    )

                    OutlinedButton(
                        onClick = {
                            com.jyotirmoyb.udhaar.util.ContactPickerHelper.launchSystemContactPicker(
                                context = context,
                                launcher = contactPickerLauncher
                            )
                        },
                        modifier = Modifier
                            .heightIn(min = 52.dp)
                            .padding(top = 4.dp)
                            .testTag("party_modal_import_contact_button"),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, PureBlack),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = PureBlack)
                    ) {
                        Icon(UdhaarIcons.Contacts, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(stringResource(R.string.ui_str_import_b034fe), style = MaterialTheme.typography.labelSmall)
                    }
                }

                var showPrimaryPhone by rememberSaveable { mutableStateOf(false) }
                var showAlternatePhone by rememberSaveable { mutableStateOf(false) }
                var showPartyUpi by rememberSaveable { mutableStateOf(false) }

                OutlinedTextField(
                    value = phoneNumber,
                    onValueChange = {
                        phoneNumber = it
                        showPrimaryPhone = true
                    },
                    label = { Text(stringResource(R.string.ui_fmt_primary_phone_auto_formats_ea3fe8, preferredCurrency.defaultCountryCode)) },
                    placeholder = { Text(stringResource(R.string.ui_fmt_98_10_db26d9, preferredCurrency.defaultCountryCode)) },
                    singleLine = true,
                    visualTransformation = if (showPrimaryPhone) VisualTransformation.None else PhoneMaskVisualTransformation,
                    trailingIcon = if (phoneNumber.isNotBlank()) {
                        {
                            AppIconButton(onClick = { showPrimaryPhone = !showPrimaryPhone }) {
                                Icon(
                                    imageVector = if (showPrimaryPhone) UdhaarIcons.VisibilityOff else UdhaarIcons.Visibility,
                                    contentDescription = if (showPrimaryPhone) stringResource(R.string.cd_hide_amounts) else stringResource(R.string.cd_show_amounts),
                                    tint = PureBlack
                                )
                            }
                        }
                    } else null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    colors = textFieldColors,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("party_modal_phone_input")
                )

                // Compact Single-Row Tag Selector
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = stringResource(R.string.party_modal_tag_section_label),
                        style = MaterialTheme.typography.labelSmall,
                        color = SecondaryInkGrey
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf("Friend", "Supplier", "Client", "Family", "Staff").forEach { presetTag ->
                            val isSelected = tagOrNotes.equals(presetTag, ignoreCase = true)
                            MonochromeTogglePill(
                                text = presetTag,
                                selected = isSelected,
                                onClick = {
                                    tagOrNotes = if (isSelected) "" else presetTag
                                }
                            )
                        }
                    }
                }

                // Collapsible "More details (Optional)" Accordion
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .heightIn(min = 48.dp)
                        .background(SubtleSurfaceGrey, RoundedCornerShape(12.dp))
                        .border(1.dp, BorderGrey, RoundedCornerShape(12.dp))
                        .clickable(role = Role.Button) { showMoreDetails = !showMoreDetails }
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                        .testTag("party_modal_toggle_more_details_button"),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.party_modal_more_details_title),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = PureBlack,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = collapsedMoreSummary.ifBlank {
                                stringResource(R.string.party_modal_more_details_subtitle)
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = SecondaryInkGrey,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Icon(
                        imageVector = if (showMoreDetails) UdhaarIcons.ExpandLess else UdhaarIcons.ExpandMore,
                        contentDescription = if (showMoreDetails) stringResource(R.string.cd_collapse_details) else stringResource(R.string.cd_expand_details),
                        tint = PureBlack
                    )
                }

                AnimatedVisibility(visible = showMoreDetails) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (photoUri.isNotBlank()) {
                            OutlinedButton(
                                onClick = { photoUri = "" },
                                shape = RoundedCornerShape(8.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier.heightIn(min = 40.dp)
                            ) {
                                Text(stringResource(R.string.ui_str_clear_16ec74), style = MaterialTheme.typography.labelSmall)
                            }
                        }

                        OutlinedTextField(
                            value = alternatePhoneNumber,
                            onValueChange = {
                                alternatePhoneNumber = it
                                showAlternatePhone = true
                            },
                            label = { Text(stringResource(R.string.ui_str_alternate_phone_optional_cab788)) },
                            placeholder = { Text(stringResource(R.string.ui_fmt_98_10_db26d9, preferredCurrency.defaultCountryCode)) },
                            singleLine = true,
                            visualTransformation = if (showAlternatePhone) VisualTransformation.None else PhoneMaskVisualTransformation,
                            trailingIcon = if (alternatePhoneNumber.isNotBlank()) {
                                {
                                    AppIconButton(onClick = { showAlternatePhone = !showAlternatePhone }) {
                                        Icon(
                                            imageVector = if (showAlternatePhone) UdhaarIcons.VisibilityOff else UdhaarIcons.Visibility,
                                            contentDescription = if (showAlternatePhone) stringResource(R.string.cd_hide_amounts) else stringResource(R.string.cd_show_amounts),
                                            tint = PureBlack
                                        )
                                    }
                                }
                            } else null,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                            colors = textFieldColors,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("party_modal_alternate_phone_input")
                        )

                        OutlinedTextField(
                            value = upiId,
                            onValueChange = {
                                upiId = it
                                showPartyUpi = true
                            },
                            label = { Text(stringResource(R.string.party_modal_upi_short_label)) },
                            placeholder = { Text(stringResource(R.string.ui_str_e_g_98_10_okaxis_1930b4)) },
                            singleLine = true,
                            visualTransformation = if (showPartyUpi) VisualTransformation.None else UpiMaskVisualTransformation,
                            trailingIcon = if (upiId.isNotBlank()) {
                                {
                                    AppIconButton(onClick = { showPartyUpi = !showPartyUpi }) {
                                        Icon(
                                            imageVector = if (showPartyUpi) UdhaarIcons.VisibilityOff else UdhaarIcons.Visibility,
                                            contentDescription = if (showPartyUpi) stringResource(R.string.cd_hide_amounts) else stringResource(R.string.cd_show_amounts),
                                            tint = PureBlack
                                        )
                                    }
                                }
                            } else null,
                            colors = textFieldColors,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("party_modal_upi_input")
                        )

                        OutlinedTextField(
                            value = email,
                            onValueChange = { email = it },
                            label = { Text(stringResource(R.string.ui_str_email_address_optional_84af0a)) },
                            placeholder = { Text(stringResource(R.string.ui_str_contact_example_com_8ff597)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                            colors = textFieldColors,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("party_modal_email_input")
                        )

                        OutlinedTextField(
                            value = tagOrNotes,
                            onValueChange = { tagOrNotes = it },
                            label = { Text(stringResource(R.string.party_modal_custom_tag_label)) },
                            singleLine = true,
                            colors = textFieldColors,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("party_modal_tag_input")
                        )

                        OutlinedTextField(
                            value = notes,
                            onValueChange = { notes = it },
                            label = { Text(stringResource(R.string.ui_str_private_notes_optional_826160)) },
                            placeholder = { Text(stringResource(R.string.ui_str_e_g_preferred_repayment_timing_5fc919)) },
                            colors = textFieldColors,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("party_modal_notes_input")
                        )

                        if (enabledCurrencies.size > 1) {
                            Text(
                                text = stringResource(R.string.ui_str_preferred_currency_e4d09c),
                                style = MaterialTheme.typography.labelSmall,
                                color = SecondaryInkGrey
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                enabledCurrencies.forEach { curr ->
                                    MonochromeTogglePill(
                                        text = curr.displayName,
                                        selected = preferredCurrency == curr,
                                        onClick = { preferredCurrency = curr },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }

                        Text(
                            text = stringResource(R.string.preferred_language_label),
                            style = MaterialTheme.typography.labelSmall,
                            color = SecondaryInkGrey
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            languages.forEach { (code, label) ->
                                MonochromeTogglePill(
                                    text = label,
                                    selected = language == code,
                                    onClick = { language = code }
                                )
                            }
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, BorderGrey, RoundedCornerShape(10.dp))
                                .background(SubtleSurfaceGrey, RoundedCornerShape(10.dp))
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.quiet_hours_override_label),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = PureBlack
                                )
                                Text(
                                    text = stringResource(R.string.quiet_hours_override_desc),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = SecondaryInkGrey
                                )
                            }
                            UdhaarAnimatedSwitch(
                                checked = quietHoursOverride,
                                onCheckedChange = { quietHoursOverride = it },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = PureWhite,
                                    checkedTrackColor = PureBlack
                                )
                            )
                        }
                    }
                }
            }

            // Pinned Sticky Bottom Bar (always visible without scrolling)
            HorizontalDivider(color = BorderGrey, thickness = 1.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .pressScaleFeedback(),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, PureBlack),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = PureBlack)
                ) {
                    Text(stringResource(R.string.ui_str_cancel_1507c4), style = MaterialTheme.typography.labelLarge)
                }
                Button(
                    onClick = {
                        if (name.trim().isEmpty()) {
                            errorText = "Please enter the Party / Contact Name."
                            return@Button
                        }
                        val entity = (initialParty ?: PartyEntity(name = "")).copy(
                            partyId = initialParty?.partyId?.takeIf { it > 0L } ?: 0L,
                            name = name.trim(),
                            phoneNumber = phoneNumber.trim(),
                            alternatePhoneNumber = alternatePhoneNumber.trim(),
                            upiId = upiId.trim(),
                            email = email.trim(),
                            tagOrNotes = tagOrNotes.trim(),
                            notes = notes.trim(),
                            photoUri = photoUri.trim(),
                            preferredCurrency = preferredCurrency,
                            language = language,
                            quietHoursOverride = quietHoursOverride
                        )
                        onSave(entity)
                    },
                    modifier = Modifier
                        .weight(1.4f)
                        .heightIn(min = 48.dp)
                        .pressScaleFeedback()
                        .testTag("save_party_modal_button"),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = PureBlack,
                        contentColor = PureWhite
                    )
                ) {
                    Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.party_modal_save_compact), style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}
