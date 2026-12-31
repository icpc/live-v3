import { useContestInfo } from "../../services/contestInfo";
import React, { useState } from "react";
import {
    Tab,
    Container,
    Box,
    Grid,
    Button,
    List,
    ListItem,
    Dialog,
} from "@mui/material";
import TabContext from "@mui/lab/TabContext";
import TabList from "@mui/lab/TabList";
import TabPanel from "@mui/lab/TabPanel";
import {
    timeMsToDuration,
    timeSecondsToDuration,
    unixTimeMsToLocalTime,
} from "../../utils";
import {
    ContestStatus,
    ContestInfo,
    GroupId,
    MediaType,
    TeamInfo,
    ProblemInfo,
    OrganizationInfo,
    GroupInfo,
    FtsMode,
    ProblemColorPolicy,
    TeamId,
    Location,
    TeamLocation,
} from "@shared/api.ts";
import { DataGrid, GridColDef } from "@mui/x-data-grid";
import Brightness1Icon from "@mui/icons-material/Brightness1";

const ContestInfoStatusTable = ({
    rows,
}: {
    rows: [React.ReactNode, React.ReactNode][];
}) => {
    return (
        <Grid container direction="column">
            {rows.map(([h, v], i) => (
                <Grid container direction="row" size={{ md: 12 }} key={i}>
                    <Grid size={{ xs: 6, md: 4 }}>{h}</Grid>
                    <Grid size={{ xs: 6, md: 8 }}>{v}</Grid>
                </Grid>
            ))}
        </Grid>
    );
};

// Anything missing is left out entirely, so an absent location renders as nothing.
const locationStr = (location?: Location | null) =>
    location?.latitude != null && location?.longitude != null
        ? `${location.latitude}, ${location.longitude}`
        : "";

const teamLocationStr = (location?: TeamLocation | null) =>
    (
        [
            ["x", location?.x],
            ["y", location?.y],
            ["rotation", location?.rotation],
        ] as const
    )
        .filter(([, value]) => value != null)
        .map(([label, value]) => `${label}: ${value}`)
        .join(", ");

const customFieldsStr = (customFields?: { [key: string]: string }) =>
    Object.entries(customFields ?? {})
        .map(([key, value]) => `${key}=${value}`)
        .join(", ");

type MediasOpener = (medias: { [key in string]: MediaType[] }) => void;

const MediasButton = ({
    label,
    medias,
    openMedias,
}: {
    label: string;
    medias: { [key in string]: MediaType[] };
    openMedias: MediasOpener;
}) => {
    // SimpleDialog maps over every array, so drop the missing and empty ones.
    const present = Object.fromEntries(
        Object.entries(medias ?? {}).filter(([, m]) => m?.length > 0),
    );
    if (Object.keys(present).length === 0) {
        return <div>-</div>;
    }
    return (
        <Button
            variant="outlined"
            color="primary"
            onClick={() => openMedias(present)}
        >
            {label}
        </Button>
    );
};

type ContestInfoStatusProps = { status: ContestStatus };

const ContestInfoStatus = ({ status }: ContestInfoStatusProps) => {
    if (!status) {
        return <div>??</div>;
    }
    switch (status.type) {
        case ContestStatus.Type.before:
            return (
                <ContestInfoStatusTable
                    rows={[
                        ["Status", "before"],
                        [
                            "Scheduled start time",
                            (status.scheduledStartAtUnixMs &&
                                unixTimeMsToLocalTime(
                                    status.scheduledStartAtUnixMs,
                                )) ||
                                "??",
                        ],
                        [
                            "Hold time",
                            (status.holdTimeMs &&
                                timeMsToDuration(status.holdTimeMs)) ||
                                "??",
                        ],
                    ]}
                />
            );
        case ContestStatus.Type.running:
            return (
                <ContestInfoStatusTable
                    rows={[
                        ["Status", "running"],
                        [
                            "Start at",
                            (status.startedAtUnixMs &&
                                unixTimeMsToLocalTime(
                                    status.startedAtUnixMs,
                                )) ||
                                "??",
                        ],
                        [
                            "Frozen at",
                            (status.frozenAtUnixMs &&
                                unixTimeMsToLocalTime(status.frozenAtUnixMs)) ||
                                "-",
                        ],
                    ]}
                />
            );
        case ContestStatus.Type.over:
            return (
                <ContestInfoStatusTable
                    rows={[
                        ["Status", "over"],
                        [
                            "Start at",
                            unixTimeMsToLocalTime(status.startedAtUnixMs),
                        ],
                        [
                            "Finish at",
                            unixTimeMsToLocalTime(status.finishAtUnixMs),
                        ],
                        [
                            "Frozen at",
                            (status.frozenAtUnixMs &&
                                unixTimeMsToLocalTime(status.frozenAtUnixMs)) ||
                                "-",
                        ],
                        [
                            "Thawed at",
                            (status.thawedAtUnixMs &&
                                unixTimeMsToLocalTime(status.thawedAtUnixMs)) ||
                                "-",
                        ],
                    ]}
                />
            );
        case ContestStatus.Type.finalized:
            return (
                <ContestInfoStatusTable
                    rows={[
                        ["Status", "finalized"],
                        [
                            "Start at",
                            unixTimeMsToLocalTime(status.startedAtUnixMs),
                        ],
                        [
                            "Finish at",
                            unixTimeMsToLocalTime(status.finishAtUnixMs),
                        ],
                        [
                            "Frozen at",
                            (status.frozenAtUnixMs &&
                                unixTimeMsToLocalTime(status.frozenAtUnixMs)) ||
                                "-",
                        ],
                        [
                            "Thawed at",
                            (status.thawedAtUnixMs &&
                                unixTimeMsToLocalTime(status.thawedAtUnixMs)) ||
                                "-",
                        ],
                        [
                            "Finalized at",
                            unixTimeMsToLocalTime(status.finalizedAtUnixMs),
                        ],
                    ]}
                />
            );
    }
};

type BasicContainerProps = {
    contestInfo: ContestInfo;
};

const InfoRowContainer = ({
    name,
    value,
}: {
    key?: string;
    name: string;
    value: React.ReactNode;
}) => {
    return (
        <Grid container direction="row">
            <Grid size={{ xs: 6, md: 4 }}>{name}</Grid>
            <Grid size={{ xs: 6, md: 8 }}>{value}</Grid>
        </Grid>
    );
};

const ContestInfoContainer = ({
    contestInfo,
    openMedias,
}: BasicContainerProps & { openMedias: MediasOpener }) => {
    return (
        <div>
            <InfoRowContainer name="ID" value={contestInfo?.id} />
            <InfoRowContainer name="Name" value={contestInfo?.name} />
            <InfoRowContainer
                name="Formal name"
                value={contestInfo?.formalName}
            />
            <InfoRowContainer
                name="Result type"
                value={contestInfo?.resultType}
            />
            <InfoRowContainer
                name="Status"
                value={<ContestInfoStatus status={contestInfo?.status} />}
            />
            <InfoRowContainer
                name="Contest length"
                value={timeMsToDuration(contestInfo?.contestLengthMs)}
            />
            <InfoRowContainer
                name="Freeze time"
                value={timeMsToDuration(contestInfo?.freezeTimeMs)}
            />
            <InfoRowContainer
                name="Penalty per wrong attempt"
                value={timeSecondsToDuration(
                    contestInfo?.penaltyPerWrongAttemptSeconds,
                )}
            />
            <InfoRowContainer
                name="Penalty rounding mode"
                value={contestInfo?.penaltyRoundingMode}
            />
            <InfoRowContainer
                name="Emulation speed"
                value={contestInfo?.emulationSpeed}
            />
            <InfoRowContainer
                name="Show team without submissions"
                value={contestInfo?.showTeamsWithoutSubmissions ? "Yes" : "No"}
            />
            <InfoRowContainer
                name="Main scoreboard group"
                value={contestInfo?.mainScoreboardGroupId ?? "all teams"}
            />
            <InfoRowContainer
                name="Location"
                value={locationStr(contestInfo?.location)}
            />
            <InfoRowContainer
                name="Logo"
                value={
                    <MediasButton
                        label="Logo"
                        medias={{ logo: contestInfo?.logo }}
                        openMedias={openMedias}
                    />
                }
            />
            <InfoRowContainer
                name="Banner"
                value={
                    <MediasButton
                        label="Banner"
                        medias={{ banner: contestInfo?.banner }}
                        openMedias={openMedias}
                    />
                }
            />
            {contestInfo?.customFields &&
                Object.entries(contestInfo.customFields).map(([key, value]) => (
                    <InfoRowContainer
                        key={key}
                        name={"Custom:" + key}
                        value={String(value)}
                    />
                ))}
        </div>
    );
};

const QueueSettingsContainer = ({ contestInfo }: BasicContainerProps) => {
    return (
        <div>
            <InfoRowContainer
                name="Time in queue normal"
                value={timeSecondsToDuration(
                    contestInfo?.queueSettings?.waitTimeSeconds,
                )}
            />
            <InfoRowContainer
                name="Time in queue FTS"
                value={timeSecondsToDuration(
                    contestInfo?.queueSettings?.firstToSolveWaitTimeSeconds,
                )}
            />
            <InfoRowContainer
                name="Time in queue featured"
                value={timeSecondsToDuration(
                    contestInfo?.queueSettings?.featuredRunWaitTimeSeconds,
                )}
            />
            <InfoRowContainer
                name="Time in queue in progress"
                value={timeSecondsToDuration(
                    contestInfo?.queueSettings?.inProgressRunWaitTimeSeconds,
                )}
            />
            <InfoRowContainer
                name="Max queue size"
                value={contestInfo?.queueSettings?.maxQueueSize}
            />
            <InfoRowContainer
                name="Max untested runs"
                value={contestInfo?.queueSettings?.maxUntestedRun}
            />
        </div>
    );
};

const orgsCustomField = (info: ContestInfo, name: string, def: string) => {
    const data = info.organizations
        .map((t) => ({
            id: t.id,
            name: t.displayName,
            value: t.customFields[name],
        }))
        .filter((t) => t.value != null && t.value != def);
    const columns = [
        { field: "id", headerName: "ID" },
        { field: "name", headerName: "Organization" },
        { field: "value", headerName: "Overridden value" },
    ];
    if (data.length == 0) return "";
    return <SimpleGrid rows={data} columns={columns} />;
};

const AwardTableColumns = (info: ContestInfo) => [
    {
        field: "id",
        headerName: "ID",
    },
    {
        field: "citation",
        headerName: "Citation",
    },
    {
        field: "maxRank",
        headerName: "Max rank",
    },
    {
        field: "minScore",
        headerName: "Min score",
    },
    {
        field: "tieBreakMode",
        headerName: "Tie-break mode",
    },
    {
        field: "organizationLimit",
        headerName: "Organization limit",
    },
    {
        field: "organizationLimitCustomField",
        headerName: "Organization limit overrides",
        renderCell: ({ value, row }) =>
            orgsCustomField(info, value, row.organizationLimit),
    },
    {
        field: "chainOrganizationLimit",
        headerName: "Chain organization limit",
    },
    {
        field: "chainOrganizationLimitCustomField",
        headerName: "Chain organization limit overrides",
        renderCell: ({ value, row }) =>
            orgsCustomField(info, value, row.chainOrganizationLimit),
    },
    {
        field: "groups",
        headerName: "Groups",
        valueGetter: (v: GroupId[]) => v.map((c) => c).join(", "),
    },
    {
        field: "excludedGroups",
        headerName: "Excluded groups",
        valueGetter: (v: GroupId[]) => v.map((c) => c).join(", "),
    },
    {
        field: "manualTeamIds",
        headerName: "Manual teams",
        valueGetter: (v: TeamId[]) => v.map((c) => c).join(", "),
    },
];

const AwardsContainer = ({ contestInfo }: BasicContainerProps) => {
    return (
        <div>
            {(contestInfo?.awardsSettings || [])?.map((chain, index) => (
                <Box
                    key={index}
                    sx={{ borderBottom: 1, borderColor: "divider" }}
                >
                    <InfoRowContainer
                        name={"Groups"}
                        value={
                            chain.groups?.length == 0
                                ? "all"
                                : chain.groups.join(", ")
                        }
                    />
                    <InfoRowContainer
                        name={"Excluded groups"}
                        value={
                            chain.excludedGroups?.length == 0
                                ? "none"
                                : chain.groups.join(", ")
                        }
                    />
                    <InfoRowContainer
                        name={"Organization Limit"}
                        value={
                            chain.organizationLimit === null
                                ? "unlimited"
                                : chain.organizationLimit
                        }
                    />
                    <InfoRowContainer
                        name={"Overridden organization limits"}
                        value={orgsCustomField(
                            contestInfo,
                            chain.organizationLimitCustomField,
                            chain.organizationLimit?.toString(),
                        )}
                    />
                    <SimpleGrid
                        rows={chain.awards}
                        columns={AwardTableColumns(contestInfo)}
                    />
                </Box>
            ))}
        </div>
    );
};

const SimpleGrid = ({ rows, columns }) => {
    if (rows == undefined) return undefined;
    return (
        <DataGrid
            rows={rows}
            columns={columns}
            initialState={{
                pagination: { paginationModel: { pageSize: 100 } },
            }}
            pageSizeOptions={[100]}
            autoHeight
            autosizeOnMount
            autosizeOptions={{ expand: true }}
            getRowHeight={() => "auto"}
            columnHeaderHeight={30}
            sx={{
                "& .MuiDataGrid-footerContainer": {
                    minHeight: 30,
                    maxHeight: 30,
                },
                "& .MuiDataGrid-cell:focus": {
                    outline: "0",
                },
            }}
        />
    );
};

export interface SimpleDialogProps {
    open: boolean;
    onClose: () => void;
    medias: { [key in string]: MediaType[] };
}

function SimpleDialog({ onClose, open, medias }: SimpleDialogProps) {
    const handleClose = () => {
        onClose();
    };
    return (
        <Dialog
            fullWidth={true}
            maxWidth={"lg"}
            onClose={handleClose}
            open={open}
        >
            <List>
                {medias &&
                    Object.entries(medias).flatMap(([key, medias]) => {
                        return medias.map((media, idx) => (
                            <ListItem key={`${key}-${idx}`}>
                                <Grid container direction="row">
                                    <Grid size={{ xs: 4, md: 2 }}>
                                        {key}
                                        {medias.length > 1
                                            ? ` [${idx + 1}]`
                                            : ""}
                                    </Grid>
                                    <Grid size={{ xs: 4, md: 3 }}>
                                        {media?.type ?? "-"}
                                    </Grid>
                                    <Grid size={{ xs: 4, md: 7 }}>
                                        {media?.url ?? "-"}
                                    </Grid>
                                </Grid>
                            </ListItem>
                        ));
                    })}
            </List>
        </Dialog>
    );
}

const colorPolicyStr = (policy: ProblemColorPolicy) => {
    switch (policy.type) {
        case ProblemColorPolicy.Type.always:
            return "always";
        case ProblemColorPolicy.Type.afterStart:
            return `${policy.colorBeforeStart ?? "none"} before start`;
        case ProblemColorPolicy.Type.whenSolved:
            return `${policy.colorBeforeSolved ?? "none"} before solved`;
        case ProblemColorPolicy.Type.beforeStart:
            return `${policy.colorAfterStart ?? "none"} after start`;
        case ProblemColorPolicy.Type.beforeSolved:
            return `${policy.colorWhenSolved ?? "none"} when solved`;
    }
};

const ProblemTableColumns: GridColDef<ProblemInfo>[] = [
    {
        field: "ordinal",
        headerName: "Order",
        type: "number",
    },
    {
        field: "id",
        headerName: "ID",
    },
    {
        field: "letter",
        headerName: "Letter",
    },
    {
        field: "name",
        headerName: "Name",
    },
    {
        field: "color",
        headerName: "Color",
        renderCell: ({ value }) =>
            value && (
                <>
                    <Brightness1Icon sx={{ color: value }} fontSize="small" />{" "}
                    {value}
                </>
            ),
    },
    {
        field: "colorPolicy",
        headerName: "Color policy",
        valueGetter: colorPolicyStr,
    },
    {
        field: "isHidden",
        headerName: "Hidden",
        type: "boolean",
    },
    {
        field: "minScore",
        headerName: "Min Score",
        type: "number",
    },
    {
        field: "maxScore",
        headerName: "Max Score",
        type: "number",
    },
    {
        field: "weight",
        headerName: "Weight",
        type: "number",
    },
    {
        field: "scoreMergeMode",
        headerName: "Merge mode",
    },
    {
        field: "ftsMode",
        headerName: "FTS mode",
        valueGetter: (v: FtsMode) => {
            switch (v.type) {
                case FtsMode.Type.auto:
                    return "auto";
                case FtsMode.Type.custom:
                    return `custom(${v.runId})`;
                case FtsMode.Type.hidden:
                    return "hidden";
            }
        },
    },
    {
        field: "uuid",
        headerName: "UUID",
    },
    {
        field: "timeLimitSeconds",
        headerName: "Time limit (s)",
        type: "number",
    },
    {
        field: "memoryLimitMegabytes",
        headerName: "Memory limit (MiB)",
        type: "number",
    },
    {
        field: "outputLimitMegabytes",
        headerName: "Output limit (MiB)",
        type: "number",
    },
    {
        field: "codeLimitKilobytes",
        headerName: "Code limit (KiB)",
        type: "number",
    },
    {
        field: "testDataCount",
        headerName: "Tests",
        type: "number",
    },
    {
        field: "customFields",
        headerName: "Custom fields",
        valueGetter: customFieldsStr,
    },
];

const TeamTableColumns = (openMedias: MediasOpener): GridColDef<TeamInfo>[] => [
    {
        field: "id",
        headerName: "ID",
    },
    {
        field: "icpcId",
        headerName: "ICPC ID",
    },
    {
        field: "name",
        headerName: "Full name",
    },
    {
        field: "shortName",
        headerName: "Display name",
    },
    {
        field: "groups",
        headerName: "Groups",
        valueGetter: (v: GroupId[]) => v.map((c) => c).join(", "),
    },
    {
        field: "hashTag",
        headerName: "HashTag",
    },
    {
        field: "organizationId",
        headerName: "Organization",
    },
    {
        field: "medias",
        headerName: "Medias",
        renderCell: ({ value }) => (
            <MediasButton
                label="Medias"
                medias={value ?? {}}
                openMedias={openMedias}
            />
        ),
    },
    {
        field: "reactionVideoTemplate",
        headerName: "Reaction video template",
        renderCell: ({ value }) => (
            <MediasButton
                label="Reaction"
                medias={{ reactionVideoTemplate: value }}
                openMedias={openMedias}
            />
        ),
    },
    {
        field: "sourceTemplate",
        headerName: "Source template",
        renderCell: ({ value }) => (
            <MediasButton
                label="Source"
                medias={{ sourceTemplate: value }}
                openMedias={openMedias}
            />
        ),
    },
    {
        field: "color",
        headerName: "Color",
        renderCell: ({ value }) =>
            value && (
                <>
                    <Brightness1Icon sx={{ color: value }} fontSize="small" />{" "}
                    {value}
                </>
            ),
    },
    {
        field: "isOutOfContest",
        headerName: "Out Of Contest",
        type: "boolean",
    },
    {
        field: "isHidden",
        headerName: "Hidden",
        type: "boolean",
    },
    {
        field: "location",
        headerName: "Location",
        valueGetter: teamLocationStr,
    },
    {
        field: "customFields",
        headerName: "Custom fields",
        valueGetter: customFieldsStr,
    },
];

const OrganizationTableColumns = (
    openMedias: MediasOpener,
): GridColDef<OrganizationInfo>[] => [
    {
        field: "id",
        headerName: "ID",
    },
    {
        field: "icpcId",
        headerName: "ICPC ID",
    },
    {
        field: "displayName",
        headerName: "Display name",
    },
    {
        field: "fullName",
        headerName: "Full name",
    },
    {
        field: "logo",
        headerName: "Logo",
        renderCell: ({ value }) => (
            <MediasButton
                label="Logos"
                medias={{ logos: value }}
                openMedias={openMedias}
            />
        ),
    },
    {
        field: "country",
        headerName: "Country",
    },
    {
        field: "countrySubdivision",
        headerName: "Country subdivision",
    },
    {
        field: "countryFlag",
        headerName: "Flags",
        renderCell: ({ value, row }) => (
            <MediasButton
                label="Flags"
                medias={{
                    countryFlag: value,
                    countrySubdivisionFlag: row.countrySubdivisionFlag,
                }}
                openMedias={openMedias}
            />
        ),
    },
    {
        field: "url",
        headerName: "URL",
    },
    {
        field: "location",
        headerName: "Location",
        valueGetter: locationStr,
    },
    {
        field: "customFields",
        headerName: "Custom fields",
        valueGetter: customFieldsStr,
    },
];

const GroupTableColumns: GridColDef<GroupInfo>[] = [
    {
        field: "id",
        headerName: "ID",
    },
    {
        field: "icpcId",
        headerName: "ICPC ID",
    },
    {
        field: "displayName",
        headerName: "Display name",
    },
    {
        field: "type",
        headerName: "Type",
    },
    {
        field: "isOutOfContest",
        headerName: "Out Of Contest",
        type: "boolean",
    },
    {
        field: "isHidden",
        headerName: "Hidden",
        type: "boolean",
    },
    {
        field: "location",
        headerName: "Location",
        valueGetter: locationStr,
    },
];

const ContestInfoPage = () => {
    const contestInfo = useContestInfo();

    const [value, setValue] = useState(
        location.hash.substring(1) !== ""
            ? location.hash.substring(1)
            : "Contest",
    );

    const handleChange = (_, newValue: string) => {
        setValue(newValue);
        location.hash = "#" + newValue;
    };

    const [open, setOpen] = useState(false);
    const [currentTeamMedias, setCurrentTeamMedias] =
        useState<{ [key in string]: MediaType[] }>();

    const handleClose = () => {
        setOpen(false);
    };

    const openMedias: MediasOpener = (medias) => {
        setCurrentTeamMedias(medias);
        setOpen(true);
    };

    return (
        <Container maxWidth={"xl"} sx={{ pt: 2 }}>
            <SimpleDialog
                open={open}
                onClose={handleClose}
                medias={currentTeamMedias}
            />
            <Box sx={{ width: "100%", typography: "body1" }}>
                <TabContext value={value}>
                    <Box sx={{ borderBottom: 1, borderColor: "divider" }}>
                        <TabList
                            onChange={handleChange}
                            aria-label="lab API tabs example"
                        >
                            <Tab label="Contest" value="Contest" />
                            <Tab label="Problems" value="Problems" />
                            <Tab label="Teams" value="Teams" />
                            <Tab label="Groups" value="Groups" />
                            <Tab label="Organizations" value="Organizations" />
                            <Tab label="Queue" value="Queue" />
                            <Tab label="Awards" value="Awards" />
                        </TabList>
                    </Box>
                    <TabPanel value="Contest">
                        <ContestInfoContainer
                            contestInfo={contestInfo}
                            openMedias={openMedias}
                        />
                    </TabPanel>
                    <TabPanel value="Problems">
                        <SimpleGrid
                            rows={contestInfo?.problems}
                            columns={ProblemTableColumns}
                        />
                    </TabPanel>
                    <TabPanel value="Teams">
                        <SimpleGrid
                            rows={contestInfo?.teams}
                            columns={TeamTableColumns(openMedias)}
                        />
                    </TabPanel>
                    <TabPanel value="Groups">
                        <SimpleGrid
                            rows={contestInfo?.groups}
                            columns={GroupTableColumns}
                        />
                    </TabPanel>
                    <TabPanel value="Organizations">
                        <SimpleGrid
                            rows={contestInfo?.organizations}
                            columns={OrganizationTableColumns(openMedias)}
                        />
                    </TabPanel>
                    <TabPanel value="Queue">
                        <QueueSettingsContainer contestInfo={contestInfo} />
                    </TabPanel>
                    <TabPanel value="Awards">
                        <AwardsContainer contestInfo={contestInfo} />
                    </TabPanel>
                </TabContext>
            </Box>
        </Container>
    );
};

export default ContestInfoPage;
